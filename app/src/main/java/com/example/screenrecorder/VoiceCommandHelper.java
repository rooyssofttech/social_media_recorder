package com.example.screenrecorder;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.util.ArrayList;
import java.util.Locale;

/**
 * 100% On-Device / System SpeechRecognizer Voice Command Helper for Screen Recorder.
 */
public final class VoiceCommandHelper {

    public interface CommandListener {
        void onVoiceCommand(String spokenText);
    }

    private final AppCompatActivity activity;
    private final CommandListener listener;
    private SpeechRecognizer recognizer;
    private final ActivityResultLauncher<String> micPermissionLauncher;

    public VoiceCommandHelper(AppCompatActivity activity, CommandListener listener) {
        this.activity = activity;
        this.listener = listener;
        this.micPermissionLauncher = activity.registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted) {
                        startListening();
                    } else {
                        Toast.makeText(activity, "Microphone permission needed for voice commands", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    public void attachMicFab() {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        FloatingActionButton fab = new FloatingActionButton(activity);
        fab.setImageResource(android.R.drawable.ic_btn_speak_now);
        fab.setContentDescription("Voice Command");
        fab.setSize(FloatingActionButton.SIZE_MINI);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        int margin = (int) (18 * activity.getResources().getDisplayMetrics().density);
        lp.setMargins(margin, margin, margin, margin * 4);
        fab.setLayoutParams(lp);
        fab.setOnClickListener(v -> triggerVoiceCommand());
        content.addView(fab);
    }

    public void triggerVoiceCommand() {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO);
            return;
        }
        startListening();
    }

    private void startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            Toast.makeText(activity, "Speech recognition unavailable on device", Toast.LENGTH_SHORT).show();
            return;
        }
        if (recognizer != null) {
            recognizer.destroy();
        }
        recognizer = SpeechRecognizer.createSpeechRecognizer(activity);
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {
                Toast.makeText(activity, "Listening for recorder command...", Toast.LENGTH_SHORT).show();
            }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onError(int error) {
                Toast.makeText(activity, "Voice command not recognized", Toast.LENGTH_SHORT).show();
            }
            @Override public void onResults(Bundle results) {
                ArrayList<String> matches = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()) {
                    listener.onVoiceCommand(matches.get(0).toLowerCase(Locale.ROOT).trim());
                }
            }
            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
        });

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault());
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        recognizer.startListening(intent);
    }

    public void destroy() {
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
    }
}
