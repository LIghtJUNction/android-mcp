package android.companion.virtualcamera;

import android.companion.virtualcamera.IVirtualCameraCallback;
import android.companion.virtualcamera.SupportedStreamConfiguration;

// Android uses int-backed enums for format, orientation and facing.
parcelable VirtualCameraConfiguration {
    SupportedStreamConfiguration[] supportedStreamConfigs;
    IVirtualCameraCallback virtualCameraCallback;
    int sensorOrientation;
    int lensFacing;
}
