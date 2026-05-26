package com.application.Witness;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.MediaController; // Import MediaController
import android.widget.Toast;
import android.widget.VideoView;      // Import VideoView

import androidx.appcompat.app.AppCompatActivity;

import com.application.Witness.R;

public class PlayerActivity extends AppCompatActivity {

    private static final String TAG = "PlayerActivity";
    private VideoView videoView;
    private MediaController mediaController;
    private Uri videoUri;
    private int currentPosition = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_player);


        videoView = findViewById(R.id.video_view);

        // Get the video URI from the intent
        videoUri = getIntent().getData();

        if (videoUri == null) {
            Log.e(TAG, "Video URI is null. Cannot play video.");
            Toast.makeText(this, "Error: Video file not found.", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        Log.d(TAG,"Received video URI: " + videoUri);


        // --- Setup MediaController (for playback controls) ---
        mediaController = new MediaController(this);
        mediaController.setAnchorView(videoView);
        videoView.setMediaController(mediaController);
        // --- End MediaController Setup ---


        // --- Set the URI and Listeners ---
        videoView.setVideoURI(videoUri);

        // Listener for when the video is prepared
        videoView.setOnPreparedListener(mp -> {
            Log.d(TAG, "Video prepared. Duration: " + videoView.getDuration());
            Toast.makeText(PlayerActivity.this, "Video ready", Toast.LENGTH_SHORT).show();
            // Hide controller initially if desired
            // mediaController.hide();
            if (currentPosition > 0) {
                videoView.seekTo(currentPosition); // Resume from saved position
            }
            videoView.start(); // Start playback when ready
        });

        // Listener for errors
        videoView.setOnErrorListener((mp, what, extra) -> {
            Log.e(TAG, "VideoView Error - what: " + what + " extra: " + extra);
            Toast.makeText(PlayerActivity.this, "Error playing video.", Toast.LENGTH_LONG).show();
            // Returning true indicates we handled the error
            finish(); // Close activity on error
            return true;
        });

        // Listener for when playback completes
        videoView.setOnCompletionListener(mp -> {
            Log.d(TAG,"Video playback completed.");
            Toast.makeText(PlayerActivity.this, "Playback finished", Toast.LENGTH_SHORT).show();

            finish();
        });



    }


    @Override
    protected void onPause() {
        super.onPause();
        if (videoView.isPlaying()) {
            currentPosition = videoView.getCurrentPosition(); // Save position
            videoView.pause();
            Log.d(TAG,"Video paused at position: " + currentPosition);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
    }


    @Override
    protected void onStop() {
        super.onStop();

        videoView.stopPlayback();
        Log.d(TAG,"Video playback stopped.");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

    }
}