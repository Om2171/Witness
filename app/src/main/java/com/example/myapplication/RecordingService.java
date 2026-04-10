package com.example.myapplication;



import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.ImageFormat;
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
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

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
        return null; // We don't provide binding, so return null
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
                    startForegroundServiceWithNotification(); // Starts foreground and the recording process
                    isRecording = true;
                } else {
                    Log.w(TAG, "Recording already in progress. Ignoring START command.");
                }
            } else if (ACTION_STOP_RECORDING.equals(action)) {
                if (isRecording) {
                    stopRecording();
                    stopForeground(true); // Remove notification
                    stopSelf(); // Stop the service itself
                    isRecording = false;
                } else {
                    Log.w(TAG, "Recording not in progress. Ignoring STOP command.");
                    // Optional: Stop the service even if recording flag is somehow false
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
            stopRecording(); // Ensure resources are released if destroyed while recording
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

        // Proceed to start recording logic after going foreground
        startActualRecording();
    }

    private void startActualRecording() {
        Log.d(TAG, "Starting actual recording process");
        if (backgroundHandler == null) {
            Log.e(TAG, "Background handler is null, cannot start recording.");
            stopSelf(); // Service cannot function without its handler
            return;
        }
        backgroundHandler.post(this::openCamera); // Run camera setup on background thread
    }

    @SuppressLint("MissingPermission") // Permissions checked in Activity and before calling openCamera
    private void openCamera() {
        Log.d(TAG, "Attempting to open camera");
        CameraManager manager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) {
            Log.e(TAG, "CameraManager is null");
            stopRecordingWithError(getString(R.string.error_camera_open));
            return;
        }

        try {
            // Choose the back camera (usually "0")
            String cameraId = null;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics characteristics = manager.getCameraCharacteristics(id);
                Integer facing = characteristics.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    break;
                }
            }
            if (cameraId == null) { // Fallback to first camera if no back camera found
                if(manager.getCameraIdList().length > 0) {
                    cameraId = manager.getCameraIdList()[0];
                } else {
                    Log.e(TAG, "No camera found on device");
                    stopRecordingWithError(getString(R.string.error_camera_open));
                    return;
                }
            }

            // Double check permissions before opening (required by API)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Log.e(TAG, "Permissions check failed right before opening camera");
                stopRecordingWithError(getString(R.string.permissions_denied));
                return;
            }

            // Get optimal video size (simplified - chooses largest available MP4 size)
            CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) {
                Log.e(TAG, "Cannot get stream configuration map");
                stopRecordingWithError(getString(R.string.error_camera_open));
                return;
            }
            Size videoSize = chooseOptimalVideoSize(map.getOutputSizes(MediaRecorder.class));


            // Setup MediaRecorder before opening camera (needed for Surface)
            if (!setupMediaRecorder(videoSize)) {
                stopRecordingWithError(getString(R.string.error_media_recorder_prepare));
                return;
            }

            // The actual call to open the camera
            manager.openCamera(cameraId, cameraStateCallback, backgroundHandler);
            Log.d(TAG, "Camera open request sent for ID: " + cameraId);

        } catch (CameraAccessException e) {
            Log.e(TAG, "Cannot access the camera.", e);
            stopRecordingWithError(getString(R.string.error_camera_open));
        } catch (SecurityException e) {
            Log.e(TAG, "Security exception opening camera.", e);
            stopRecordingWithError(getString(R.string.permissions_denied));
        } catch (Exception e) { // Catch generic exceptions during setup
            Log.e(TAG, "Unexpected error during camera setup.", e);
            stopRecordingWithError("Unexpected error: " + e.getMessage());
        }
    }

    private final CameraDevice.StateCallback cameraStateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(@NonNull CameraDevice camera) {
            Log.d(TAG, "Camera " + camera.getId() + " opened");
            cameraDevice = camera;
            // Important: Start capture session only *after* the camera is opened
            startCaptureSession();
        }

        @Override
        public void onDisconnected(@NonNull CameraDevice camera) {
            Log.w(TAG, "Camera disconnected: " + camera.getId());
            camera.close(); // Release the disconnected camera
            cameraDevice = null;
            // Optionally: Handle reconnection logic if desired, or stop recording
            if (isRecording) {
                stopRecordingWithError("Camera disconnected");
            }
        }

        @Override
        public void onError(@NonNull CameraDevice camera, int error) {
            Log.e(TAG, "Camera Error: " + camera.getId() + " error: " + error);
            camera.close(); // Release the errored camera
            cameraDevice = null;
            // Stop recording process with error
            stopRecordingWithError(getString(R.string.error_camera_open) + " Code: " + error);
        }
    };

    private boolean setupMediaRecorder(@NonNull Size videoSize) {
        Log.d(TAG, "Setting up MediaRecorder");
        mediaRecorder = new MediaRecorder();

        try {
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE); // Camera2 provides the surface
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);

            currentOutputFile = getOutputMediaFile();
            if (currentOutputFile == null) {
                Log.e(TAG, "Failed to create output file");
                releaseMediaRecorder(); // Clean up partially initialized recorder
                return false;
            }
            mediaRecorder.setOutputFile(currentOutputFile.getAbsolutePath());


            mediaRecorder.setVideoEncodingBitRate(10000000); // Example: 10 Mbps
            mediaRecorder.setVideoFrameRate(30); // Example: 30 FPS
            // Use the chosen video size
            mediaRecorder.setVideoSize(videoSize.getWidth(), videoSize.getHeight());
            mediaRecorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);

            // Optional: Set orientation hint based on device orientation if needed
            // int rotation = getWindowManager().getDefaultDisplay().getRotation(); // Cannot access WindowManager in Service
            // mediaRecorder.setOrientationHint( ORIENTATION_MAPPING.get(rotation) ); // Complex to get reliably

            mediaRecorder.prepare();
            Log.d(TAG, "MediaRecorder prepared");
            mediaRecorderSurface = mediaRecorder.getSurface(); // Get the surface AFTER prepare!
            return true;

        } catch (IOException e) {
            Log.e(TAG, "MediaRecorder prepare() failed", e);
            releaseMediaRecorder();
            if (currentOutputFile != null) currentOutputFile.delete(); // Delete empty file
            currentOutputFile = null;
            return false;
        } catch (IllegalStateException e) {
            Log.e(TAG, "MediaRecorder configuration failed", e);
            releaseMediaRecorder();
            if (currentOutputFile != null) currentOutputFile.delete();
            currentOutputFile = null;
            return false;
        }
    }

    private Size chooseOptimalVideoSize(Size[] choices) {
        // Simple logic: Prefer 1920x1080 or the largest available standard ratio if 1080p not found
        List<Size> supportedSizes = Arrays.asList(choices);
        for (Size size : supportedSizes) {
            if (size.getWidth() == 1920 && size.getHeight() == 1080) {
                Log.d(TAG,"Selected optimal size: 1920x1080");
                return size;
            }
        }
        // If 1080p not found, choose the largest with a standard 16:9 aspect ratio approx
        Size largestSize = null;
        for (Size size : supportedSizes) {
            if(Math.abs((double)size.getWidth() / size.getHeight() - 16.0/9.0) < 0.01) { // Check aspect ratio
                if (largestSize == null || (size.getWidth() * size.getHeight() > largestSize.getWidth() * largestSize.getHeight())) {
                    largestSize = size;
                }
            }
        }

        if(largestSize != null) {
            Log.d(TAG, "Selected largest 16:9 size: " + largestSize);
            return largestSize;
        }

        // Fallback: return the largest area overall if no 16:9 found
        largestSize = Collections.max(supportedSizes, (a, b) -> Long.compare((long) a.getWidth() * a.getHeight(), (long) b.getWidth() * b.getHeight()));
        Log.d(TAG, "Falling back to largest size: " + largestSize);
        return largestSize;

    }


    private void startCaptureSession() {
        Log.d(TAG, "Starting capture session");
        if (cameraDevice == null || mediaRecorderSurface == null || backgroundHandler == null) {
            Log.e(TAG, "Cannot start capture session - camera, surface or handler is null");
            stopRecordingWithError("Capture session setup failed (null resources)");
            return;
        }

        try {
            // Create a CaptureRequest.Builder for video recording
            captureRequestBuilder = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);

            // Add the MediaRecorder surface to the request builder
            captureRequestBuilder.addTarget(mediaRecorderSurface);


            // Create the CameraCaptureSession
            // Need a List of Surfaces for createCaptureSession
            List<Surface> outputSurfaces = new ArrayList<>(1);
            outputSurfaces.add(mediaRecorderSurface);
            // Note: If you needed a preview Surface, add it here too.

            cameraDevice.createCaptureSession(outputSurfaces, sessionStateCallback, backgroundHandler);
            Log.d(TAG, "Capture session creation request sent.");

        } catch (CameraAccessException e) {
            Log.e(TAG, "Failed to create capture session", e);
            stopRecordingWithError(getString(R.string.error_create_capture_session));
        } catch(IllegalStateException e){
            Log.e(TAG, "Illegal state during capture session setup (Camera closed?)", e);
            stopRecordingWithError("Capture session setup failed (Illegal state)");
        }
    }

    private final CameraCaptureSession.StateCallback sessionStateCallback = new CameraCaptureSession.StateCallback() {
        @Override
        public void onConfigured(@NonNull CameraCaptureSession session) {
            Log.d(TAG, "CameraCaptureSession configured: " + session);
            cameraCaptureSession = session;

            if (captureRequestBuilder == null || backgroundHandler == null) {
                Log.e(TAG, "CaptureRequest Builder or handler null in onConfigured");
                stopRecordingWithError("Capture session config failed (null request/handler)");
                return;
            }

            try {
                // Start sending frames to the MediaRecorder Surface
                session.setRepeatingRequest(captureRequestBuilder.build(), null, backgroundHandler);
                Log.d(TAG, "Set repeating request for recording.");

                // --- CRITICAL: Start MediaRecorder AFTER the session is configured and repeating request sent ---
                try {
                    mediaRecorder.start();
                    Log.i(TAG, "MediaRecorder started successfully!");
                    isRecording = true; // Explicitly set again, though should be true already
                    updateNotification(true); // Update notification to show it's actively recording
                } catch (IllegalStateException e) {
                    // This can happen if start() is called in the wrong state (e.g., already started, or after stop/release)
                    Log.e(TAG, "MediaRecorder failed to start.", e);
                    stopRecordingWithError("Failed to start MediaRecorder.");
                }


            } catch (CameraAccessException e) {
                Log.e(TAG, "Failed to start capture request", e);
                stopRecordingWithError(getString(R.string.error_create_capture_session));
            } catch (IllegalStateException e) {
                Log.e(TAG, "Illegal state setting repeating request (Session closed?)", e);
                stopRecordingWithError("Failed to start recording (Session state issue)");
            }
        }

        @Override
        public void onConfigureFailed(@NonNull CameraCaptureSession session) {
            Log.e(TAG, "Failed to configure CameraCaptureSession");
            // Pass a generic error message
            stopRecordingWithError(getString(R.string.error_create_capture_session));
        }

        @Override
        public void onClosed(@NonNull CameraCaptureSession session) {
            Log.d(TAG, "CameraCaptureSession closed");
            // Set the session variable to null if needed for state management
            if (cameraCaptureSession != null && cameraCaptureSession.equals(session)) {
                cameraCaptureSession = null;
            }
        }
    };


    private void stopRecording() {
        Log.d(TAG, "Stopping recording");
        isRecording = false; // Set recording flag to false first

        // Stop recording sequence:
        // 1. Stop MediaRecorder
        // 2. Stop repeating requests in capture session (optional but good practice)
        // 3. Close capture session
        // 4. Close camera device
        // 5. Release MediaRecorder


        // Stop MediaRecorder (handle potential exceptions)
        if (mediaRecorder != null) {
            try {
                // Important: Check if session exists before stopping requests
                if (cameraCaptureSession != null) {
                    try {
                        cameraCaptureSession.stopRepeating(); // Stop feeding frames
                        cameraCaptureSession.abortCaptures();  // Cancel pending captures
                        Log.d(TAG, "Capture session repeating request stopped.");
                    } catch (CameraAccessException e) {
                        Log.e(TAG, "Error stopping repeating requests", e);
                    } catch(IllegalStateException e) {
                        Log.e(TAG,"Illegal state stopping session (already closed?)", e);
                    }
                }
                mediaRecorder.stop(); // Stop encoding/saving
                Log.d(TAG, "MediaRecorder stopped.");

            } catch (IllegalStateException e) {
                // This might happen if stop() is called before start() or after release()
                Log.w(TAG, "IllegalStateException stopping MediaRecorder. May already be stopped or released.", e);
                // Continue cleanup even if stop failed, file might be corrupted
            } catch (RuntimeException e) {
                // RuntimeException can be thrown by stop() if called in an invalid state
                Log.e(TAG, "RuntimeException stopping media recorder. File might be unusable.", e);
                if (currentOutputFile != null) {
                    Log.d(TAG,"Deleting potentially corrupt file: " + currentOutputFile.getName());
                    currentOutputFile.delete();
                    currentOutputFile = null;
                }
            } finally {
                // Release regardless of whether stop succeeded or failed
                releaseMediaRecorder();
            }
        }

        // Close the CameraCaptureSession
        if (cameraCaptureSession != null) {
            try {
                cameraCaptureSession.close();
                Log.d(TAG, "CameraCaptureSession closed.");
            } catch (IllegalStateException e){
                Log.e(TAG,"Illegal state closing session (already closed?)", e);
            } finally {
                cameraCaptureSession = null;
            }

        }

        // Close the CameraDevice
        if (cameraDevice != null) {
            try {
                cameraDevice.close();
                Log.d(TAG, "CameraDevice closed.");
            } catch(IllegalStateException e){
                Log.e(TAG,"Illegal state closing camera device (already closed?)", e);
            } finally {
                cameraDevice = null;
            }

        }


        if (currentOutputFile != null) {
            String filePath = currentOutputFile.getAbsolutePath();
            Log.i(TAG, "Video saved to: " + filePath);
            // Inform the user via Toast (running on whichever thread calls this, potentially background)
            // For user feedback, consider sending a broadcast or using a Handler to post to main thread
            // Handler(Looper.getMainLooper()).post(() -> Toast.makeText(this, getString(R.string.file_saved_at, filePath), Toast.LENGTH_LONG).show());
            currentOutputFile = null; // Reset for next recording
        }
        Log.d(TAG, "Recording resources released.");
        updateNotification(false); // Update notification state if needed before stopping foreground

    }

    // Helper method to handle error conditions during start/recording
    private void stopRecordingWithError(String errorMessage) {
        Log.e(TAG, "Stopping recording due to error: " + errorMessage);
        if (isRecording) {
            // Try to clean up resources as gracefully as possible
            stopRecording();
        } else {
            // If error happened before recording really started, still release resources
            releaseMediaRecorder();
            if (cameraCaptureSession != null) { cameraCaptureSession.close(); cameraCaptureSession = null;}
            if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null;}
            if(currentOutputFile != null) { currentOutputFile.delete(); currentOutputFile= null;} // Delete unusable file
        }
        // Stop the service itself after cleanup attempt
        stopForeground(true); // Remove notification
        stopSelf(); // Stop service
    }


    private void releaseMediaRecorder() {
        Log.d(TAG, "Releasing MediaRecorder");
        if (mediaRecorder != null) {
            try {
                mediaRecorder.reset(); // Clear configuration
                mediaRecorder.release(); // Release object
            } catch (Exception e) {
                Log.e(TAG,"Exception releasing MediaRecorder", e);
            } finally {
                mediaRecorder = null;
                mediaRecorderSurface = null; // Surface belongs to MediaRecorder, invalid after release
                isRecording = false; // Ensure flag is false after release
            }
        }
    }


    private File getOutputMediaFile() {
        // Use app-specific directory (getExternalFilesDir) which doesn't require storage permission on API 19+
        // For older APIs, you might need WRITE_EXTERNAL_STORAGE permission.
        File mediaStorageDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);

        if (mediaStorageDir == null) {
            Log.e(TAG, "Failed to get external files directory for movies.");
            return null;
        }

        // Create the storage directory if it does not exist
        if (!mediaStorageDir.exists()) {
            if (!mediaStorageDir.mkdirs()) {
                Log.e(TAG, "Failed to create directory: " + mediaStorageDir.getAbsolutePath());
                return null;
            }
        }

        // Create a media file name
        String timeStamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(new Date());
        File mediaFile = new File(mediaStorageDir.getPath() + File.separator + "VID_" + timeStamp + ".mp4");
        Log.d(TAG,"Output file path: "+mediaFile.getAbsolutePath());

        return mediaFile;
    }


    // --- Notification Handling ---

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            CharSequence name = getString(R.string.recording_notification_channel_name);
            String description = getString(R.string.recording_notification_channel_desc);
            int importance = NotificationManager.IMPORTANCE_LOW; // Low importance = less intrusive
            NotificationChannel channel = new NotificationChannel(NOTIFICATION_CHANNEL_ID, name, importance);
            channel.setDescription(description);
            // Register the channel with the system; you can't change the importance
            // or other notification behaviors after this
            NotificationManager notificationManager = getSystemService(NotificationManager.class);
            if (notificationManager != null) {
                notificationManager.createNotificationChannel(channel);
                Log.d(TAG,"Notification channel created");
            } else {
                Log.e(TAG,"NotificationManager is null, cannot create channel");
            }
        }
    }

    private Notification buildNotification() {
        // Intent to potentially open the app when notification is clicked (optional)
        // Intent notificationIntent = new Intent(this, MainActivity.class);
        // PendingIntent pendingIntent = PendingIntent.getActivity(this, 0, notificationIntent, PendingIntent.FLAG_IMMUTABLE);

        // Simple notification without interaction
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(getString(R.string.notification_text))
                .setSmallIcon(R.mipmap.ic_launcher) // Replace with your actual notification icon
                // .setContentIntent(pendingIntent) // Uncomment to make notification clickable
                .setOngoing(true) // Makes the notification non-dismissible
                .setSilent(true); // Less intrusive sound/vibration if importance is higher


        return builder.build();
    }

    // Optional: Update notification content (e.g., show recording duration)
    private void updateNotification(boolean recordingActive) {
        NotificationManager notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if(notificationManager == null) return;

        String text = recordingActive ? "Recording in progress..." : getString(R.string.notification_text) ; // Update text if needed

        Notification notification = new NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
                .setContentTitle(getString(R.string.notification_title))
                .setContentText(text)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setOngoing(true)
                .setSilent(true)
                .build();
        notificationManager.notify(NOTIFICATION_ID, notification);
        Log.d(TAG, "Notification updated. Recording: " + recordingActive);
    }

    // --- Background Thread Handling ---

    private void startBackgroundThread() {
        Log.d(TAG,"Starting background thread");
        backgroundThread = new HandlerThread("CameraBackground");
        backgroundThread.start();
        backgroundHandler = new Handler(backgroundThread.getLooper());
    }

    private void stopBackgroundThread() {
        Log.d(TAG,"Stopping background thread");
        if (backgroundThread != null) {
            // QuitSafely posts a message to the handler queue to quit after processing existing messages.
            backgroundThread.quitSafely();
            try {
                // Wait for the thread to die
                backgroundThread.join(500); // Wait max 500ms
                backgroundThread = null;
                backgroundHandler = null;
                Log.d(TAG,"Background thread stopped");
            } catch (InterruptedException e) {
                Log.e(TAG, "Interrupted while stopping background thread", e);
                Thread.currentThread().interrupt(); // Restore interrupted status
            }
        }
    }
}