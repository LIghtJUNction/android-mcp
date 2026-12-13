package android.companion.virtualcamera;

import android.companion.virtualcamera.VirtualCameraConfiguration;

// Binder ABI of the Android 15+ virtual_camera service. Method order is significant.
interface IVirtualCameraService {
    boolean registerCamera(IBinder owner, in VirtualCameraConfiguration config, int deviceId);
    void unregisterCamera(IBinder owner);
    String getCameraId(IBinder owner);
}
