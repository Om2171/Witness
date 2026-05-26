package com.application.Witness;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Log;
import android.util.Size;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.application.Witness.R;
import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationServices;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class RecordingService extends Service {

    private static final String TAG = "RecordingService";
    public static final String ACTION_START_RECORDING = "your.package.name.ACTION_START_RECORDING";
    public static final String ACTION_STOP_RECORDING = "your.package.name.ACTION_STOP_RECORDING";

    private static final String NOTIFICATION_CHANNEL_ID = "RecordingChannel";
    private static final int NOTIFICATION_ID = 12345;

    private MediaRecorder mediaRecorder;
    private CameraDevice cameraDevice;
    private CameraCaptureSession cameraCaptureSession;
    private CaptureRequest.Builder captureRequestBuilder;
    private HandlerThread backgroundThread;
    private Handler backgroundHandler;
    private Surface mediaRecorderSurface;

    private File currentOutputFile;
    private boolean isRecording = false;

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.d(TAG, "onCreate");
        startBackgroundThread();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Log.d(TAG, "onStartCommand received action: " + (intent != null ? intent.getAction() : "null intent"));
        if (intent != null) {
            String action = intent.getAction();
            if (ACTION_START_RECORDING.equals(action)) {
                if (!isRecording) {
                    startForegroundServiceWithNotification();
                    isRecording = true;
                } else {
                    Log.w(TAG, "Recording already in progress. Ignoring START command.");
                }
            } else if (ACTION_STOP_RECORDING.equals(action)) {
                if (isRecording) {
                    stopRecording();
                    stopForeground(true);
                    stopSelf();
                    isRecording = false;
                } else {
                    Log.w(TAG, "Recording not in progress. Ignoring STOP command.");
                    stopForeground(true);
                    stopSelf();
                }
            }
        } else {
            Log.e(TAG, "Received null intent in onStartCommand. Stopping service.");
            stopSelf();
        }

        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        Log.d(TAG, "onDestroy");
        if (isRecording) {
            stopRecording();
        }
        stopBackgroundThread();
        super.onDestroy();
    }

    private void startForegroundServiceWithNotification() {
        Log.d(TAG, "Starting foreground service");
        Notification notification = buildNotification();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        startActualRecording();
    }

    private void startActualRecording() {
        Log.d(TAG, "Starting actual recording process");
        if (backgroundHandler == null) {
            Log.e(TAG, "Background handler is null, cannot start recording.");
            stopSelf();
            return;
        }
        backgroundHandler.post(this::openCamera);
    }

    @SuppressLint("MissingPermission")
    private void openCamera() {
        Log.d(TAG, "Attempting to open camera");
        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) {
            Log.e(TAG, "CameraManager is null");
            stopRecordingWithError(getString(R.string.error_camera_open));
            return;
        }

        try {
            String cameraId = null;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    break;
                }
            }
            if (cameraId == null) {
                if(manager.getCameraIdList().length > 0) {
                    cameraId = manager.getCameraIdList()[0];
                } else {
                    Log.e(TAG, "No camera found on device");
                    stopRecordingWithError(getString(R.string.error_camera_open));
                    return;
                }
            }

            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Log.e(TAG, "Permissions check failed right before opening camera");
                stopRecordingWithError(getString(R.string.permissions_denied));
                return;
            }

            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                Log.e(TAG, "Cannot get stream configuration map");
                stopRecordingWithError(getString(R.string.error_camera_open));
                return;
            }
            Size videoSize = chooseOptimalVideoSize(map.getOutputSizes(MediaRecorder.class));

            if (!setupMediaRecorder(videoSize)) {
                stopRecordingWithError(getString(R.string.error_media_recorder_prepare));
                return;
            }

            manager.openCamera(cameraId, cameraStateCallback, backgroundHandler);
            Log.d(TAG, "Camera open request sent for ID: " + cameraId);

        } catch (CameraAccessException e) {
            Log.e(TAG, "Cannot access the camera.", e);
            stopRecordingWithError(getString(R.string.error_camera_open));
        } catch (SecurityException e) {
            Log.e(TAG, "Security exception opening camera.", e);
            stopRecordingWithError(getString(R.string.permissions_denied));
        } catch (Exception e) {
            Log.e(TAG, "Unexpected error during camera setup.", e);
            stopRecordingWithError("Unexpected error: " + e.getMessage());
        }
    }

    private final CameraDevice.StateCallback cameraStateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice camera) {
            Log.d(TAG, "Camera " + camera.getId() + " opened");
            cameraDevice = camera;
            startCaptureSession();
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice camera) {
            Log.w(TAG, "Camera disconnected: " + camera.getId());
            camera.close();
            cameraDevice = null;
            if (isRecording) {
                stopRecordingWithError("Camera disconnected");
            }
        }

        @Override
        public void onError(@NonNull CameraDevice camera, int error) {
            Log.e(TAG, "Camera Error: " + camera.getId() + " error: " + error);
            camera.close();
            cameraDevice = null;
            stopRecordingWithError(getString(R.string.error_camera_open) + " Code: " + error);
        }
    };

    private boolean setupMediaRecorder(@NonNull Size videoSize) {
        Log.d(TAG, "setupMediaRecorder running");
        mediaRecorder = new MediaRecorder();

        try {
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);

            currentOutputFile = getOutputMediaFile();
            if (currentOutputFile == null) {
                Log.e(TAG, "Failed to create output file");
                releaseMediaRecorder();
                return false;
            }
            mediaRecorder.setOutputFile(currentOutputFile.getAbsolutePath());

            mediaRecorder.setVideoEncodingBitRate(10000000);
            mediaRecorder.setVideoFrameRate(30);
            mediaRecorder.setVideoSize(videoSize.getWidth(), videoSize.getHeight());
            mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);

            mediaRecorder.prepare();
            Log.d(TAG, "MediaRecorder prepared");
            mediaRecorderSurface = mediaRecorder.getSurface();
            return true;

        } catch (IOException | IllegalStateException e) {
            Log.e(TAG, "MediaRecorder setup failed", e);
            releaseMediaRecorder();
            if (currentOutputFile != null) currentOutputFile.delete();
            currentOutputFile = null;
            return false;
        }
    }

    private Size chooseOptimalVideoSize(Size[] choices) {
        List<Size> supportedSizes = Arrays.asList(choices);
        for (Size size : supportedSizes) {
            if (size.getWidth() == 1920 && size.getHeight() == 1080) {
                return size;
            }
        }
        Size largestSize = null;
        for (Size size : supportedSizes) {
            if(Math.abs((double)size.getWidth() / size.getHeight() - 16.0/9.0) < 0.01) {
                if (largestSize == null || (size.getWidth() * size.getHeight() > largestSize.getWidth() * largestSize.getHeight())) {
                    largestSize = size;
                }
            }
        }
        if(largestSize != null) return largestSize;
        return Collections.max(supportedSizes, (a, b) -> Long.compare((long) a.getWidth() * a.getHeight(), (long) b.getWidth() * b.getHeight()));
    }

    private void startCaptureSession() {
        Log.d(TAG, "Starting capture session");
        if (cameraDevice == null || mediaRecorderSurface == null || backgroundHandler == null) {
            Log.e(TAG, "Cannot start capture session - resources null");
            stopRecordingWithError("Capture session setup failed (null resources)");
            return;
        }

        try {
            captureRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            captureRequestBuilder.addTarget(mediaRecorderSurface);

            List<Surface> outputSurfaces = new ArrayList<>(1);
            outputSurfaces.add(mediaRecorderSurface);

            cameraDevice.createCaptureSession(outputSurfaces, sessionStateCallback, backgroundHandler);
            Log.d(TAG, "Capture session creation request sent.");

        } catch (CameraAccessException | IllegalStateException e) {
            Log.e(TAG, "Failed to create capture session", e);
            stopRecordingWithError("Capture session setup failed");
        }
    }

    private final CameraCaptureSession.StateCallback sessionStateCallback = new CameraCaptureSession.StateCallback() {
        @Override
        public void onConfigured(@NonNull CameraCaptureSession session) {
            Log.d(TAG, "CameraCaptureSession configured");
            cameraCaptureSession = session;

            if (captureRequestBuilder == null || backgroundHandler == null) {
                stopRecordingWithError("Capture session config failed");
                return;
            }

            try {
                session.setRepeatingRequest(captureRequestBuilder.build(), null, backgroundHandler);

                try {
                    mediaRecorder.start();
                    Log.i(TAG, "MediaRecorder started successfully!");
                    isRecording = true;
                    updateNotification(true);

                    // --- INTEGRATED: Dispatches the SMS immediately after camera verification triggers successfully ---
                    checkAndSendEmergencyAlert();

                } catch (IllegalStateException e) {
                    Log.e(TAG, "MediaRecorder failed to start.", e);
                    stopRecordingWithError("Failed to start MediaRecorder.");
                }

            } catch (CameraAccessException | IllegalStateException e) {
                Log.e(TAG, "Failed to start capture request", e);
                stopRecordingWithError("Failed to start recording");
            }
        }

        @Override
        public void onConfigureFailed(@NonNull CameraCaptureSession session) {
            Log.e(TAG, "Failed to configure CameraCaptureSession");
            stopRecordingWithError(getString(R.string.error_create_capture_session));
        }

        @Override
        public void onClosed(@NonNull CameraCaptureSession session) {
            if (cameraCaptureSession != null && cameraCaptureSession.equals(session)) {
                cameraCaptureSession = null;
            }
        }
    };

    // --- WRAPPED EMERGENCY CORE FEATURE METHOD ---
    // --- INTEGRATED MULTI-CONTACT INDIAN FORMAT SMS BROADCASTING ENGINE ---
    private void checkAndSendEmergencyAlert() {
        SharedPreferences prefs = getSharedPreferences("EmergencyPrefs", Context.MODE_PRIVATE);
        boolean isSharingOn = prefs.getBoolean("isSharingOn", false);
        // Updated key to "contactNumbers" to fetch the whole list string
        String savedContactsString = prefs.getString("contactNumbers", "");

        if (isSharingOn && !savedContactsString.isEmpty()) {
            Log.d(TAG, "Emergency criteria met. Gathering GPS location coordinates...");
            FusedLocationProviderClient fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);

            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                fusedLocationClient.getLastLocation().addOnSuccessListener(location -> {
                    String smsMessage;
                    if (location != null) {
                        // Corrected web-safe format for click-to-open map directions natively on standard devices
                        smsMessage = "Emergency Alert! Camera application started recording. Current Location:\n" +
                                "https://maps.google.com/?q=" + location.getLatitude() + "," + location.getLongitude();
                    } else {
                        smsMessage = "Emergency Alert! Recording started, but exact GPS location is currently unavailable.";
                    }

                    try {
                        android.telephony.SmsManager smsManager;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            smsManager = this.getSystemService(android.telephony.SmsManager.class);
                        } else {
                            smsManager = android.telephony.SmsManager.getDefault();
                        }

                        if (smsManager != null) {
                            // Parse the comma-separated database string into individual phone number items
                            String[] contactList = savedContactsString.split(",");

                            for (String singleContact : contactList) {
                                String cleanTarget = singleContact.trim();
                                if (!cleanTarget.isEmpty()) {
                                    smsManager.sendTextMessage(cleanTarget, null, smsMessage, null, null);
                                    Log.i(TAG, "Emergency SMS successfully sent to target: " + cleanTarget);
                                }
                            }
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Failed executing multi-SMS broadcast delivery", e);
                    }
                });
            } else {
                Log.w(TAG, "GPS permissions missing from active framework container context state.");
            }
        }
    }

    private void stopRecording() {
        Log.d(TAG, "Stopping recording");
        isRecording = false;

        if (mediaRecorder != null) {
            try {
                if (cameraCaptureSession != null) {
                    try {
                        cameraCaptureSession.stopRepeating();
                        cameraCaptureSession.abortCaptures();
                    } catch (Exception e) {
                        Log.e(TAG, "Error stopping requests", e);
                    }
                }
                mediaRecorder.stop();
            } catch (Exception e) {
                Log.w(TAG, "Error stopping MediaRecorder", e);
                if (currentOutputFile != null) {
                    currentOutputFile.delete();
                    currentOutputFile = null;
                }
            } finally {
                releaseMediaRecorder();
            }
        }

        if (cameraCaptureSession != null) {
            try { cameraCaptureSession.close(); } catch (Exception e) {}
            cameraCaptureSession = null;
        }

        if (cameraDevice != null) {
            try { cameraDevice.close(); } catch (Exception e) {}
            cameraDevice = null;
        }

        if (currentOutputFile != null) {
            currentOutputFile = null;
        }
        updateNotification(false);
    }

    private void stopRecordingWithError(String errorMessage) {
        Log.e(TAG, "Stopping recording due to error: " + errorMessage);
        if (isRecording) {
            stopRecording();
        } else {
            releaseMediaRecorder();
            if (cameraCaptureSession != null) { cameraCaptureSession.close(); cameraCaptureSession = null;}
            if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null;}
            if(currentOutputFile != null) { currentOutputFile.delete(); currentOutputFile= null;}
        }
        stopForeground(true);
        stopSelf();
    }

    private void releaseMediaRecorder() {
        if (mediaRecorder != null) {
            try {
                mediaRecorder.reset();
                mediaRecorder.release();
            } catch (Exception e) {
                Log.e(TAG,"Exception releasing MediaRecorder", e);
            } finally {
                mediaRecorder = null;
                mediaRecorderSurface = null;
                isRecording = false;
            }
        }
    }

    private File getOutputMediaFile() {
        File mediaStorageDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        if (mediaStorageDir == null) return null;

        if (!mediaStorageDir.exists() && !mediaStorageDir.mkdirs()) {
            return null;
        }

        String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        return new File(mediaStorageDir.getPath() + File.separator + "VID_" + timeStamp + ".mp4");
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            CharSequence name = getString(R.string.recording_notification_channel_name);
            String description = getString(R.string.recording_notification_channel_desc);
            NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, name, NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(description);
            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            if (notificationManager != null) {
                notificationManager.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildNotification() {
        return new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(getString(R.string.notification_text))
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .setSilent(true)
                .build();
    }

    private void updateNotification(boolean recordingActive) {
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if(notificationManager == null) return;

        String text = recordingActive ? "Recording in progress..." : getString(R.string.notification_text) ;

        Notification notification = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .setSilent(true)
                .build();
        notificationManager.notify(NOTIFICATION_ID, notification);
    }

    private void startBackgroundThread() {
        backgroundThread = new HandlerThread("CameraBackground");
        backgroundThread.start();
        backgroundHandler = new Handler(backgroundThread.getLooper());
    }

    private void stopBackgroundThread() {
        if (backgroundThread != null) {
            backgroundThread.quitSafely();
            try {
                backgroundThread.join(500);
                backgroundThread = null;
                backgroundHandler = null;
            } catch (InterruptedException e) {
                Log.e(TAG, "Interrupted while stopping background thread", e);
                Thread.currentThread().interrupt();
            }
        }
    }
}