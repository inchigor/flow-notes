use std::time::{Duration, Instant};

const PERIOD: Duration = Duration::from_secs(90);
const DEBOUNCE: Duration = Duration::from_secs(4);
const INITIAL_BACKOFF: Duration = Duration::from_secs(15);
const MAX_BACKOFF: Duration = Duration::from_secs(300);

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) enum Trigger {
    Dirty,
    Open,
    Periodic,
    Retry,
    Manual,
}

pub(super) struct Schedule {
    periodic: Instant,
    dirty: Option<Instant>,
    open: Option<Instant>,
    retry: Option<Instant>,
    failures: u32,
}

impl Schedule {
    pub(super) fn new(now: Instant) -> Self {
        Self {
            periodic: now + PERIOD,
            dirty: None,
            open: Some(now),
            retry: None,
            failures: 0,
        }
    }

    pub(super) fn changed(&mut self, now: Instant) {
        self.dirty = Some(now + DEBOUNCE);
    }

    pub(super) fn opened(&mut self, now: Instant) {
        self.open.get_or_insert(now);
    }

    pub(super) fn next(&self) -> Instant {
        let next = [self.dirty, self.open, self.retry]
            .into_iter()
            .flatten()
            .fold(self.periodic, Instant::min);
        self.retry.map_or(next, |retry| next.max(retry))
    }

    pub(super) fn take(&mut self, now: Instant) -> Option<Trigger> {
        if self.next() > now {
            return None;
        }
        let due = |deadline: Option<Instant>| deadline.is_some_and(|at| at <= now);
        let retry = due(self.retry);
        let periodic = self.periodic <= now;
        let open = due(self.open);
        let dirty = due(self.dirty);
        if periodic {
            self.periodic = now + PERIOD;
        }
        if open {
            self.open = None;
        }
        if dirty {
            self.dirty = None;
        }
        if retry {
            self.retry = None;
            Some(Trigger::Retry)
        } else if periodic {
            Some(Trigger::Periodic)
        } else if open {
            Some(Trigger::Open)
        } else if dirty {
            Some(Trigger::Dirty)
        } else {
            None
        }
    }

    pub(super) fn backed_off(&self, now: Instant) -> bool {
        self.retry.is_some_and(|at| at > now)
    }

    pub(super) fn finished(&mut self, now: Instant, success: bool, more: bool) {
        self.periodic = now + PERIOD;
        if success {
            self.retry = None;
            self.failures = 0;
            if more {
                self.dirty.get_or_insert(now + DEBOUNCE);
            }
        } else {
            let delay = INITIAL_BACKOFF
                .saturating_mul(1 << self.failures.min(5))
                .min(MAX_BACKOFF);
            self.failures = self.failures.saturating_add(1);
            self.retry = Some(now + delay);
        }
    }

    pub(super) fn reset(&mut self, now: Instant) {
        *self = Self::new(now);
        self.open = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    fn s(seconds: u64) -> Duration {
        Duration::from_secs(seconds)
    }

    #[test]
    fn debounces_edits_and_preserves_a_new_edit_during_a_pass() {
        let start = Instant::now();
        let mut schedule = Schedule::new(start);
        assert_eq!(schedule.take(start), Some(Trigger::Open));
        schedule.changed(start + s(1));
        schedule.changed(start + s(3));
        assert_eq!(schedule.take(start + s(6)), None);
        assert_eq!(schedule.take(start + s(7)), Some(Trigger::Dirty));
        schedule.changed(start + s(9));
        schedule.finished(start + s(10), true, true);
        assert_eq!(schedule.take(start + s(12)), None);
        assert_eq!(schedule.take(start + s(13)), Some(Trigger::Dirty));
        schedule.finished(start + s(14), true, false);
        assert_eq!(schedule.take(start + s(103)), None);
        assert_eq!(schedule.take(start + s(104)), Some(Trigger::Periodic));
    }

    #[test]
    fn backs_off_despite_edits_and_foreground_events_and_recovers() {
        let start = Instant::now();
        let mut schedule = Schedule::new(start);
        schedule.take(start);
        schedule.finished(start, false, false);
        schedule.opened(start + s(1));
        schedule.changed(start + s(2));
        assert_eq!(schedule.take(start + s(14)), None);
        assert_eq!(schedule.take(start + s(15)), Some(Trigger::Retry));
        schedule.finished(start + s(15), false, false);
        assert_eq!(schedule.take(start + s(44)), None);
        assert_eq!(schedule.take(start + s(45)), Some(Trigger::Retry));
        schedule.finished(start + s(46), true, false);
        schedule.opened(start + s(47));
        assert_eq!(schedule.take(start + s(47)), Some(Trigger::Open));
    }
}
