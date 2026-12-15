// SPDX-License-Identifier: GPL-2.0-or-later OR LGPL-3.0-or-later

// The prefix of every ObjC++ file of reims-vgpu's guest bundle where it is built for iOS, in
// place of its src/RgfxSdkCompat.h (which declares macOS 27 names for older macOS SDKs).
//
// The bundle is written against the macOS SDK. The iOS SDK declares the same Metal and IOKit
// interfaces and marks the Mac-only members unavailable (managed storage, the 24-bit depth
// formats, the render-target barrier, didModifyRange:, IOConnectAddClient), which makes a use
// of one an error. The bundle's uses stay as they are: they are the paths a Mac application
// takes, and iOS's Metal never hands the device those values. So the two frameworks' headers
// are read here once with the unavailability marks lifted, and nowhere else.
#ifndef IDROID_RGFX_IOS_PREFIX_H_
#define IDROID_RGFX_IOS_PREFIX_H_

#include <Availability.h>
#include <os/availability.h>

#pragma push_macro("API_UNAVAILABLE")
#pragma push_macro("__API_UNAVAILABLE")
#undef API_UNAVAILABLE
#undef __API_UNAVAILABLE
#define API_UNAVAILABLE(...)
#define __API_UNAVAILABLE(...)
#import <Metal/Metal.h>
#include <IOKit/IOKitLib.h>
#include <IOKit/IOReturn.h>
#pragma pop_macro("__API_UNAVAILABLE")
#pragma pop_macro("API_UNAVAILABLE")

// A Mac's GPU location, which the iOS SDK leaves out altogether (MTLDevice.h on macOS).
typedef NS_ENUM(NSUInteger, MTLDeviceLocation) {
	MTLDeviceLocationBuiltIn = 0,
	MTLDeviceLocationSlot = 1,
	MTLDeviceLocationExternal = 2,
	MTLDeviceLocationUnspecified = NSUIntegerMax,
};

// Metal 4's tensor planes and forward-progress names, which the iOS 27 SDK declares and the 26
// SDK does not. The bundle is written against macOS 27's Metal (its src/RgfxSdkCompat.h declares
// these there), so four of its units name them and do not compile without them here
// (RgfxCommandObjects, RgfxComputePipelineState, RgfxMetalDevice+Unsupported, RgfxTexture).
// The names are all the build needs: the guest's Metal answers the two properties, and each use
// asks respondsToSelector: first, while the tensor methods are refused by RGFX_UNSUPPORTED
// before anything is called. The types are the ones the code treats them as: a plane is an
// index, a progress use is an integer (Automatic 0, Weak 1, SIMDGroupParallel 2), minLOD is a
// float (the bundle's own textures answer - (float)minLOD), and the attachments are an object.
#if __IPHONE_OS_VERSION_MAX_ALLOWED < 270000
typedef NSInteger MTLTensorPlaneType;
typedef NSInteger MTLForwardProgressUsage;
@class MTLTensorBufferAttachments;
@interface MTLTextureViewDescriptor (RgfxIOS26)
@property (nonatomic) float minLOD;
@end
@interface MTLComputePipelineDescriptor (RgfxIOS26)
@property (nonatomic) MTLForwardProgressUsage forwardProgressUsage;
@end
#endif

#endif
