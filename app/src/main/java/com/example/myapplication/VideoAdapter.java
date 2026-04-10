package com.example.myapplication;


import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.io.File;
import java.util.List;
import java.util.Locale;
import java.text.SimpleDateFormat;
import java.util.Date;

public class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VideoViewHolder> {

    private final List<File> videoFiles;
    private final OnItemClickListener listener;

    // Interface for click events
    public interface OnItemClickListener {
        void onItemClick(File videoFile);
    }

    public VideoAdapter(List<File> videoFiles, OnItemClickListener listener) {
        this.videoFiles = videoFiles;
        this.listener = listener;
    }

    @NonNull
    @Override
    public VideoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.list_item_video, parent, false);
        return new VideoViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VideoViewHolder holder, int position) {
        File currentFile = videoFiles.get(position);
        holder.bind(currentFile, listener);
    }

    @Override
    public int getItemCount() {
        return videoFiles.size();
    }

    // ViewHolder class
    static class VideoViewHolder extends RecyclerView.ViewHolder {
        private final TextView textViewFileName;

        VideoViewHolder(@NonNull View itemView) {
            super(itemView);
            textViewFileName = itemView.findViewById(R.id.textViewFileName);
        }

        void bind(final File videoFile, final OnItemClickListener listener) {
            // Show filename and maybe size/date
            long fileSizeInMB = videoFile.length() / (1024 * 1024);
            String lastModified = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    .format(new Date(videoFile.lastModified()));
            String displayText = String.format(Locale.getDefault(), "%s\n(%d MB, %s)",
                    videoFile.getName(), fileSizeInMB, lastModified);
            textViewFileName.setText(displayText);
            itemView.setOnClickListener(v -> listener.onItemClick(videoFile));
        }
    }
}
