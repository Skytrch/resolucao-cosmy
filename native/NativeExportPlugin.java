package com.cosmy.resolucao;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;

import androidx.media3.common.Effect;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.DefaultEncoderFactory;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.Effects;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.ProgressHolder;
import androidx.media3.transformer.Transformer;
import androidx.media3.transformer.VideoEncoderSettings;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Collections;

@CapacitorPlugin(name = "NativeExport")
public class NativeExportPlugin extends Plugin {
    private final Handler main = new Handler(Looper.getMainLooper());
    private FileOutputStream inStream;
    private File inFile;
    private Transformer transformer;
    private PluginCall activeCall;
    private boolean running;

    @PluginMethod
    public void beginInput(PluginCall call) {
        try {
            if (inStream != null) inStream.close();
            if (inFile != null) inFile.delete();
            inFile = new File(getContext().getCacheDir(), "in_" + System.currentTimeMillis() + ".mp4");
            inStream = new FileOutputStream(inFile);
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void inputChunk(PluginCall call) {
        try {
            inStream.write(Base64.decode(call.getString("data"), Base64.DEFAULT));
            call.resolve();
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void endInput(PluginCall call) {
        try {
            inStream.close();
            inStream = null;
            JSObject r = new JSObject();
            r.put("path", inFile.getAbsolutePath());
            call.resolve(r);
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    @PluginMethod
    public void cancel(PluginCall call) {
        main.post(() -> {
            running = false;
            if (transformer != null) transformer.cancel();
            if (activeCall != null) {
                activeCall.reject("cancelado");
                activeCall = null;
            }
        });
        call.resolve();
    }

    @PluginMethod
    public void exportVideo(PluginCall call) {
        try {
            String path = call.getString("path");
            JSObject d = call.getData();
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(path);
            int w = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = Integer.parseInt(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            String rotS = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
            r.release();
            int rot = rotS == null ? 0 : Integer.parseInt(rotS);
            if (rot == 90 || rot == 270) { int t = w; w = h; h = t; }
            int[] os = CosmyEffect.outSize(w, h, (float) d.optDouble("ratio", 0));
            double fps = d.optDouble("fps", 30);
            long br = (long) Math.max(4e6, Math.min(80e6, os[0] * (double) os[1] * 30 * 0.28 * Math.pow(fps / 30.0, 0.8)));
            activeCall = call;
            startExport(call, path, new CosmyEffect(d), br, true);
        } catch (Exception e) {
            call.reject(String.valueOf(e.getMessage()));
        }
    }

    private void startExport(final PluginCall call, final String path, final CosmyEffect fx, final long br, final boolean high) {
        main.post(() -> {
            try {
                Context ctx = getContext();
                final File out = new File(ctx.getCacheDir(), "cosmy_" + System.currentTimeMillis() + ".mp4");
                EditedMediaItem em = new EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(new File(path))))
                        .setEffects(new Effects(Collections.<AudioProcessor>emptyList(), Collections.<Effect>singletonList(fx)))
                        .build();
                VideoEncoderSettings.Builder vb = new VideoEncoderSettings.Builder().setBitrate((int) br);
                if (high) {
                    vb.setEncodingProfileLevel(MediaCodecInfo.CodecProfileLevel.AVCProfileHigh,
                            MediaCodecInfo.CodecProfileLevel.AVCLevel51);
                }
                DefaultEncoderFactory enc = new DefaultEncoderFactory.Builder(ctx)
                        .setRequestedVideoEncoderSettings(vb.build()).build();
                transformer = new Transformer.Builder(ctx)
                        .setVideoMimeType(MimeTypes.VIDEO_H264)
                        .setEncoderFactory(enc)
                        .addListener(new Transformer.Listener() {
                            @Override
                            public void onCompleted(Composition composition, ExportResult exportResult) {
                                running = false;
                                save(call, out);
                            }

                            @Override
                            public void onError(Composition composition, ExportResult exportResult, ExportException e) {
                                if (high && running) {
                                    startExport(call, path, fx, br, false);
                                } else if (activeCall != null) {
                                    running = false;
                                    activeCall = null;
                                    call.reject(String.valueOf(e.getMessage()) + " [" + e.getErrorCodeName() + "]");
                                }
                            }
                        }).build();
                running = true;
                transformer.start(em, out.getAbsolutePath());
                poll();
            } catch (Exception e) {
                running = false;
                activeCall = null;
                call.reject(String.valueOf(e.getMessage()));
            }
        });
    }

    private void poll() {
        main.postDelayed(() -> {
            if (!running || transformer == null) return;
            ProgressHolder h = new ProgressHolder();
            if (transformer.getProgress(h) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                JSObject o = new JSObject();
                o.put("value", h.progress);
                notifyListeners("progress", o);
            }
            poll();
        }, 300);
    }

    private void save(final PluginCall call, final File f) {
        new Thread(() -> {
            try {
                if (Build.VERSION.SDK_INT < 29) throw new Exception("Android antigo");
                ContentValues v = new ContentValues();
                v.put(MediaStore.Video.Media.DISPLAY_NAME, f.getName());
                v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                v.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ResolucaoCosmy");
                v.put(MediaStore.Video.Media.IS_PENDING, 1);
                Context ctx = getContext();
                Uri uri = ctx.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
                OutputStream os = ctx.getContentResolver().openOutputStream(uri);
                FileInputStream is = new FileInputStream(f);
                byte[] buf = new byte[1 << 20];
                int n;
                while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                is.close();
                os.close();
                ContentValues v2 = new ContentValues();
                v2.put(MediaStore.Video.Media.IS_PENDING, 0);
                ctx.getContentResolver().update(uri, v2, null, null);
                f.delete();
                activeCall = null;
                call.resolve();
            } catch (Exception e) {
                activeCall = null;
                call.reject(String.valueOf(e.getMessage()));
            }
        }).start();
    }
}
