#import <AppKit/AppKit.h>
#import <ImageIO/ImageIO.h>

static NSURL *fileURL(const char *path) {
    return [NSURL fileURLWithPath:[NSString stringWithUTF8String:path]];
}

// Validate using the decoder's actual type and a pixel budget before decoding.
int fn_image_thumbnail(const char *input, const char *output, int pixels) {
    @autoreleasepool {
        NSDictionary *sourceOptions = @{(id)kCGImageSourceShouldCache: @NO};
        CGImageSourceRef source = CGImageSourceCreateWithURL((CFURLRef)fileURL(input),
                                                             (CFDictionaryRef)sourceOptions);
        if (!source) return 0;
        NSString *type = (NSString *)CGImageSourceGetType(source);
        NSArray *types = @[@"public.jpeg", @"public.png", @"org.webmproject.webp",
                           @"public.heic", @"public.heif", @"com.compuserve.gif",
                           @"com.microsoft.bmp"];
        NSUInteger kind = type ? [types indexOfObject:type] : NSNotFound;
        NSDictionary *props = (NSDictionary *)CGImageSourceCopyPropertiesAtIndex(source, 0, NULL);
        long long width = [props[(id)kCGImagePropertyPixelWidth] longLongValue];
        long long height = [props[(id)kCGImagePropertyPixelHeight] longLongValue];
        [props release];
        int result = 0;
        if (kind != NSNotFound && width > 0 && height > 0 && width <= 32768 &&
            height <= 32768 && width * height <= 100000000) {
            NSDictionary *options = @{
                (id)kCGImageSourceCreateThumbnailFromImageAlways: @YES,
                (id)kCGImageSourceCreateThumbnailWithTransform: @YES,
                (id)kCGImageSourceThumbnailMaxPixelSize: @(pixels),
                (id)kCGImageSourceShouldCacheImmediately: @YES,
            };
            CGImageRef image = CGImageSourceCreateThumbnailAtIndex(source, 0, (CFDictionaryRef)options);
            if (image) {
                CGImageDestinationRef dest = CGImageDestinationCreateWithURL(
                    (CFURLRef)fileURL(output), CFSTR("public.png"), 1, NULL);
                if (dest) {
                    CGImageDestinationAddImage(dest, image, NULL);
                    if (CGImageDestinationFinalize(dest)) result = (int)kind + 1;
                    CFRelease(dest);
                }
                CGImageRelease(image);
            }
        }
        CFRelease(source);
        return result;
    }
}

// WKWebView can omit clipboard images which macOS puts on the board as TIFF.
int fn_image_clipboard(const char *output) {
    @autoreleasepool {
        NSPasteboard *board = [NSPasteboard generalPasteboard];
        // Preserve the usual paste interaction when a textual representation is present.
        if ([board availableTypeFromArray:@[NSPasteboardTypeString, NSPasteboardTypeFileURL]]) return 0;
        NSData *png = [board dataForType:NSPasteboardTypePNG];
        if (!png) {
            NSData *tiff = [board dataForType:NSPasteboardTypeTIFF];
            if (tiff.length == 0 || tiff.length > 32 * 1024 * 1024) return 0;
            NSBitmapImageRep *image = [NSBitmapImageRep imageRepWithData:tiff];
            if (!image || image.pixelsWide > 32768 || image.pixelsHigh > 32768 ||
                (long long)image.pixelsWide * image.pixelsHigh > 100000000) return -1;
            png = [image representationUsingType:NSBitmapImageFileTypePNG properties:@{}];
        }
        if (png.length == 0) return 0;
        if (png.length > 24 * 1024 * 1024) return -1;
        return [png writeToURL:fileURL(output) atomically:NO] ? 1 : -1;
    }
}
