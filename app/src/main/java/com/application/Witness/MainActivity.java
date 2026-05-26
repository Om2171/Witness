package com.application.Witness;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.content.ContextCompat;

import com.application.Witness.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MainActivity extends AppCompatActivity {

    private Button startButton;
    private Button stopButton;
    private Button showVideosButton;
    private Button emergencyButton; // New button for settings dialog

    private SharedPreferences sharedPreferences;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        sharedPreferences = getSharedPreferences("EmergencyPrefs", Context.MODE_PRIVATE);

        startButton = findViewById(R.id.startButton);
        stopButton = findViewById(R.id.stopButton);
        showVideosButton = findViewById(R.id.showVideosButton);
        emergencyButton = findViewById(R.id.emergencyButton); // Make sure to add this ID to your activity_main.xml layout

        startButton.setOnClickListener(v -> checkPermissionsAndStart());
        stopButton.setOnClickListener(v -> stopRecordingService());

        showVideosButton.setOnClickListener(v -> {
            Intent intent = new Intent(MainActivity.this, VideoListActivity.class);
            startActivity(intent);

        });

        // Click listener to prompt the custom settings dialog box
        showEthicalWarningDialog();
        emergencyButton.setOnClickListener(v -> showEmergencyDialog());
    }
    private void showEthicalWarningDialog() {
        // 1. Build the alert dialog frame
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle(getString(R.string.legal_warning_title));
        builder.setMessage(getString(R.string.legal_warning_message));

        // Make it non-cancelable so the user can't dismiss it early by tapping outside
        builder.setCancelable(false);

        // 2. Create and display the dialog
        final AlertDialog alert = builder.create();
        alert.show();

        // 3. Use a Handler to automatically close the window after exactly 1 second (1000ms)
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (alert.isShowing() && !isFinishing()) {
                alert.dismiss();
            }
        }, 3000); // 1000 milliseconds = 1 second
    }

    private final ActivityResultLauncher<String[]> requestPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), permissions -> {
                boolean allGranted = true;
                for (Boolean granted : permissions.values()) {
                    if (!granted) {
                        allGranted = false;
                        break;
                    }
                }
                if (allGranted) {
                    startRecordingService();
                } else {
                    Toast.makeText(this, R.string.permissions_denied, Toast.LENGTH_SHORT).show();
                }
            });

    private void checkPermissionsAndStart() {
        List<String> permissionsToRequest = new ArrayList<>();

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.CAMERA);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.RECORD_AUDIO);
        }

        // --- ADDED FOR EMERGENCY FEATURE ---
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.SEND_SMS);
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionsToRequest.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        // ------------------------------------

        // Foreground service permissions for newer Android versions
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { // API 33+
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { // API 34+
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.FOREGROUND_SERVICE_CAMERA) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.FOREGROUND_SERVICE_CAMERA);
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.FOREGROUND_SERVICE_MICROPHONE) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE);
            }
        }

        if (permissionsToRequest.isEmpty()) {
            startRecordingService();
        } else {
            requestPermissionLauncher.launch(permissionsToRequest.toArray(new String[0]));
        }
    }

    private void startRecordingService() {
        Intent serviceIntent = new Intent(this, RecordingService.class);
        serviceIntent.setAction(RecordingService.ACTION_START_RECORDING);
        ContextCompat.startForegroundService(this, serviceIntent);
        Toast.makeText(this, R.string.recording_started, Toast.LENGTH_SHORT).show();
        updateButtonStates(true); // isRecording = true
    }

    private void stopRecordingService() {
        Intent serviceIntent = new Intent(this, RecordingService.class);
        serviceIntent.setAction(RecordingService.ACTION_STOP_RECORDING);
        startService(serviceIntent);
        Toast.makeText(this, R.string.recording_stopped, Toast.LENGTH_SHORT).show();
        updateButtonStates(false); // isRecording = false
    }

    private void updateButtonStates(boolean isRecording) {
        startButton.setEnabled(!isRecording);
        stopButton.setEnabled(isRecording);
    }

    // Displays the popup window managing emergency parameters
    private void showEmergencyDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_emergency_settings, null);
        builder.setView(dialogView);

        SwitchCompat switchLocation = dialogView.findViewById(R.id.switchLocationSharing);
        EditText etContactInput = dialogView.findViewById(R.id.etContactInput);
        Button btnAddContact = dialogView.findViewById(R.id.btnAddContact);
        LinearLayout contactContainer = dialogView.findViewById(R.id.contactContainer);

        // Read saved string list and parse into an editable ArrayList
        String savedContacts = sharedPreferences.getString("contactNumbers", "");
        List<String> currentList = new ArrayList<>();
        if (!savedContacts.isEmpty()) {
            currentList.addAll(Arrays.asList(savedContacts.split(",")));
        }

        switchLocation.setChecked(sharedPreferences.getBoolean("isSharingOn", false));
        switchLocation.setOnCheckedChangeListener((b, isChecked) ->
                sharedPreferences.edit().putBoolean("isSharingOn", isChecked).apply());

        // Helper closure to build list items dynamically
        Runnable refreshContactListUI = new Runnable() {
            @Override
            public void run() {
                contactContainer.removeAllViews();
                for (String number : currentList) {
                    View row = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_emergency_contact, null);
                    TextView tvNum = row.findViewById(R.id.tvContactNumber);
                    ImageButton btnRemove = row.findViewById(R.id.btnRemoveContact);

                    tvNum.setText(number);

                    // Clicking the individual close mark deletes that specific entry
                    btnRemove.setOnClickListener(v -> {
                        currentList.remove(number);
                        saveListToPreferences(currentList);
                        run(); // Re-trigger UI refresh
                    });
                    contactContainer.addView(row);
                }
            }
        };

        // Initialize list UI display
        refreshContactListUI.run();

        // Iterative Add Button implementation
        btnAddContact.setOnClickListener(v -> {
            String inputNum = etContactInput.getText().toString().trim().replaceAll("\\s+", "");

            if (inputNum.length() == 10) {
                // Auto append Indian dialing prefix internally
                String formattedNum = "+91" + inputNum;

                if (!currentList.contains(formattedNum)) {
                    currentList.add(formattedNum);
                    saveListToPreferences(currentList);
                    refreshContactListUI.run(); // Update display rows
                    etContactInput.setText(""); // Reset clean input view state
                    Toast.makeText(this, "Added: " + formattedNum, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Number already added!", Toast.LENGTH_SHORT).show();
                }
            } else {
                Toast.makeText(this, "Please enter a valid 10-digit phone number", Toast.LENGTH_SHORT).show();
            }
        });

        builder.setPositiveButton("Done", null);
        builder.show();
    }

    // Helper method to join lists cleanly back to standard storage format strings
    private void saveListToPreferences(List<String> list) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            String joined = String.join(",", list);
            sharedPreferences.edit().putString("contactNumbers", joined).apply();
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                sb.append(list.get(i));
                if (i < list.size() - 1) sb.append(",");
            }
            sharedPreferences.edit().putString("contactNumbers", sb.toString()).apply();
        }
    }
}