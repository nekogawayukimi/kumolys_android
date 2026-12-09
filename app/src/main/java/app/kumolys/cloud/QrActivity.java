package app.kumolys.cloud;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * Lit le code QR de Réglages › Appareils connectés (kumolys://connect?server=…) avec l'appareil
 * photo arrière (Camera2) et ZXing. Renvoie l'adresse du serveur.
 */
public final class QrActivity extends Activity {
    private TextureView preview;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private HandlerThread thread;
    private Handler bg;
    private final MultiFormatReader decoder = new MultiFormatReader();
    private volatile boolean done;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        decoder.setHints(hints);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff000000);
        preview = new TextureView(this);
        root.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        TextView hint = new TextView(this);
        hint.setText(R.string.qr_hint);
        hint.setTextColor(0xffffffff);
        hint.setTextSize(16);
        hint.setGravity(Gravity.CENTER);
        hint.setBackgroundColor(0x99000000);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        hint.setPadding(pad, pad * 3, pad, pad);
        root.addView(hint, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        thread = new HandlerThread("qr");
        thread.start();
        bg = new Handler(thread.getLooper());
        if (preview.isAvailable()) open();
        else preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
                open();
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture s) {
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });
    }

    @Override
    protected void onPause() {
        close();
        if (thread != null) thread.quitSafely();
        thread = null;
        super.onPause();
    }

    private void close() {
        if (session != null) session.close();
        if (camera != null) camera.close();
        if (reader != null) reader.close();
        session = null;
        camera = null;
        reader = null;
    }

    private static Size pick(Size[] sizes, int maxPixels) {
        Size best = sizes[0];
        for (Size s : sizes) {
            int px = s.getWidth() * s.getHeight();
            if (px <= maxPixels && px > best.getWidth() * best.getHeight()) best = s;
            else if (best.getWidth() * best.getHeight() > maxPixels && px < best.getWidth() * best.getHeight()) best = s;
        }
        return best;
    }

    @SuppressLint("MissingPermission")
    private void open() {
        CameraManager cm = getSystemService(CameraManager.class);
        try {
            String id = null;
            for (String c : cm.getCameraIdList()) {
                Integer facing = cm.getCameraCharacteristics(c).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    id = c;
                    break;
                }
            }
            if (id == null && cm.getCameraIdList().length > 0) id = cm.getCameraIdList()[0];
            if (id == null) {
                fail();
                return;
            }
            StreamConfigurationMap map = cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                fail();
                return;
            }
            Size an = pick(map.getOutputSizes(ImageFormat.YUV_420_888), 1280 * 720);
            Size pv = pick(map.getOutputSizes(SurfaceTexture.class), 1920 * 1080);
            reader = ImageReader.newInstance(an.getWidth(), an.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(this::analyze, bg);
            SurfaceTexture tex = preview.getSurfaceTexture();
            tex.setDefaultBufferSize(pv.getWidth(), pv.getHeight());
            Surface surface = new Surface(tex);
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice d) {
                    camera = d;
                    try {
                        CaptureRequest.Builder b = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        b.addTarget(surface);
                        b.addTarget(reader.getSurface());
                        b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        d.createCaptureSession(Arrays.asList(surface, reader.getSurface()),
                                new CameraCaptureSession.StateCallback() {
                                    @Override
                                    public void onConfigured(CameraCaptureSession s) {
                                        session = s;
                                        try {
                                            s.setRepeatingRequest(b.build(), null, bg);
                                        } catch (CameraAccessException | IllegalStateException e) {
                                            fail();
                                        }
                                    }

                                    @Override
                                    public void onConfigureFailed(CameraCaptureSession s) {
                                        fail();
                                    }
                                }, bg);
                    } catch (CameraAccessException e) {
                        fail();
                    }
                }

                @Override
                public void onDisconnected(CameraDevice d) {
                    d.close();
                }

                @Override
                public void onError(CameraDevice d, int error) {
                    d.close();
                    fail();
                }
            }, bg);
        } catch (CameraAccessException | SecurityException | IllegalArgumentException e) {
            fail();
        }
    }

    private void analyze(ImageReader r) {
        Image img = r.acquireLatestImage();
        if (img == null) return;
        try {
            if (done) return;
            Image.Plane y = img.getPlanes()[0];
            ByteBuffer buf = y.getBuffer();
            int w = img.getWidth();
            int h = img.getHeight();
            int stride = y.getRowStride();
            byte[] data = new byte[stride * h];
            buf.get(data, 0, Math.min(data.length, buf.remaining()));
            PlanarYUVLuminanceSource src = new PlanarYUVLuminanceSource(data, stride, h, 0, 0, w, h, false);
            Result res;
            try {
                res = decoder.decodeWithState(new BinaryBitmap(new HybridBinarizer(src)));
            } catch (Exception e) {
                return;
            } finally {
                decoder.reset();
            }
            String server = PageActivity.serverFromLink(Uri.parse(res.getText()));
            if (server == null && res.getText().startsWith("https://")) server = PageActivity.normalize(res.getText());
            if (server == null) return;
            done = true;
            String s = server;
            runOnUiThread(() -> {
                setResult(RESULT_OK, new Intent().putExtra(PageActivity.EXTRA_SERVER, s));
                finish();
            });
        } finally {
            img.close();
        }
    }

    private void fail() {
        runOnUiThread(() -> {
            Toast.makeText(this, R.string.qr_camera_failed, Toast.LENGTH_LONG).show();
            finish();
        });
    }
}
