package com.example.myapplication;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;



public class VideoListActivity extends AppCompatActivity implements VideoAdapter.OnItemClickListener {

    private static final String TAG = "VideoListActivity";
    private RecyclerView recyclerView;
    private VideoAdapter videoAdapter;
    private TextView textViewEmpty;
    private List<File> videoFileList = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_video_list);

        recyclerView = findViewById(R.id.recyclerViewVideos);
        textViewEmpty = findViewById(R.id.textViewEmpty);

        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        videoAdapter = new VideoAdapter(videoFileList, this);
        recyclerView.setAdapter(videoAdapter);

        // Load videos on create, or potentially move to onResume for refresh
        loadVideoFiles();
    }

    private void loadVideoFiles() {
        videoFileList.clear(); // Clear previous list
        File mediaStorageDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES);

        if (mediaStorageDir != null && mediaStorageDir.exists()) {
            File[] files = mediaStorageDir.listFiles((dir, name) -> name.toLowerCase().endsWith(".mp4")); // Filter for mp4

            if (files != null && files.length > 0) {
                videoFileList.addAll(Arrays.asList(files));
                // Sort by last modified date, newest first
                Collections.sort(videoFileList, Comparator.comparingLong(File::lastModified).reversed());

                Log.d(TAG, "Found " + videoFileList.size() + " video files.");
            }
        } else {
            Log.e(TAG,"Video directory not found or doesn't exist: " + (mediaStorageDir != null ? mediaStorageDir.getAbsolutePath() : "null"));
        }

        // Update UI based on whether files were found
        if (videoFileList.isEmpty()) {
            recyclerView.setVisibility(View.GONE);
            textViewEmpty.setVisibility(View.VISIBLE);
        } else {
            recyclerView.setVisibility(View.VISIBLE);
            textViewEmpty.setVisibility(View.GONE);
            videoAdapter.notifyDataSetChanged(); // Tell the adapter the data has changed
        }
    }
    @Override
    public void onItemClick(File videoFile) {
        Log.d(TAG, "Video clicked: " + videoFile.getName());

        // Use FileProvider to get a content URI
        String authority = this.getPackageName() + ".fileprovider";
        Uri videoUri = FileProvider.getUriForFile(this, authority, videoFile);

        if (videoUri != null) {
            Intent intent = new Intent(this, PlayerActivity.class); // Target new/modified Activity
            intent.setData(videoUri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            try {
                startActivity(intent);
            } catch (ActivityNotFoundException | SecurityException e) {
                // Handle errors...
            }
        }
    }
    private void openPlayStoreForVideoPlayer() {
        try {
            Intent playStoreIntent = new Intent(Intent.ACTION_VIEW);
            playStoreIntent.setData(Uri.parse("market://details?id=com.mxtech.videoplayer.ad"));
            startActivity(playStoreIntent);
        } catch (ActivityNotFoundException e) {
            Intent webIntent = new Intent(Intent.ACTION_VIEW);
            webIntent.setData(Uri.parse("https://play.google.com/store/apps/details?id=com.mxtech.videoplayer.ad"));
            startActivity(webIntent);
        }
    }

//    @Override
//    public void onItemClick(File videoFile) {
//        Log.d(TAG, "Video clicked: " + videoFile.getName());
//
//        // Use FileProvider to get a content URI
//        String authority = this.getPackageName() + ".fileprovider";
//        Uri videoUri = FileProvider.getUriForFile(this, authority,videoFile);
//
//        if (videoUri != null) {
//            Intent intent = new Intent(Intent.ACTION_VIEW);
//            intent.setDataAndType(videoUri, "video/mp4");
//            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
//            intent.addCategory(Intent.CATEGORY_DEFAULT);
//         intent.setPackage("com.android.gallery3d");// Grant permission to the receiving app
//
//            try {
//                // Verify that an app exists to receive the intent
//                if (intent.resolveActivity(getPackageManager()) != null) {
//                    startActivity(Intent.createChooser(intent, "Open video with"));
//                } else {
//                    Log.e(TAG,"No application found to handle video VIEW intent");
//                    Toast.makeText(this, "No app found to play this video.", Toast.LENGTH_SHORT).show();
//                }
//            } catch (ActivityNotFoundException e) {
//                Log.e(TAG,"ActivityNotFoundException launching video player", e);
//                Toast.makeText(this, "Error opening video player.", Toast.LENGTH_SHORT).show();
//            } catch (SecurityException e) {
//                // This can happen if FLAG_GRANT_READ_URI_PERMISSION is missing or FileProvider isn't set up correctly
//                Log.e(TAG, "SecurityException launching video player. Check FileProvider setup and URI permissions.", e);
//                Toast.makeText(this, "Permission denied opening video.", Toast.LENGTH_SHORT).show();
//            }
//        } else {
//            Log.e(TAG, "Failed to get Content URI for file: "+videoFile.getAbsolutePath());
//            Toast.makeText(this, "Error accessing video file.", Toast.LENGTH_SHORT).show();
//        }
//    }

    // Optional: Refresh list when returning to the activity
    @Override
    protected void onResume() {
        super.onResume();
        // Reloading here ensures list is updated if user recorded new videos
        // and came back. Could be optimized if performance is an issue.
        loadVideoFiles();
    }
}