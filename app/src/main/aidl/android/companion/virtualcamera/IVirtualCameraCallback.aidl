package android.companion.virtualcamera;

import android.view.Surface;

oneway interface IVirtualCameraCallback {
    void onStreamConfigured(int id, in Surface output, int width, int height, int format);
    void onProcessCaptureRequest(int id, int frameNumber);
    void onStreamClosed(int id);
}
