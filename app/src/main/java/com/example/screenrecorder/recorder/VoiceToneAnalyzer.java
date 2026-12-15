package com.example.screenrecorder.recorder;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaRecorder;
import android.net.Uri;

import androidx.annotation.NonNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Analyzes a user's recorded or uploaded voice sample to extract their actual
 * fundamental pitch (F0 in Hz) and map it to a matching TTS pitch multiplier.
 */
public final class VoiceToneAnalyzer {

    private static final int SAMPLE_RATE = 16000;
    private static final int RECORD_DURATION_MS = 3500;

    public static final class VoiceToneResult {
        public final float pitchHz;
        public final float ttsPitch;
        public final boolean isMaleTone;

        public VoiceToneResult(float pitchHz, float ttsPitch) {
            this.pitchHz = pitchHz;
            this.ttsPitch = ttsPitch;
            this.isMaleTone = pitchHz < 165f;
        }
    }

    public interface Callback {
        void onResult(@NonNull VoiceToneResult result);

        void onError(@NonNull String message);
    }

    private VoiceToneAnalyzer() {
    }

    @SuppressLint("MissingPermission")
    public static void recordAndAnalyze(@NonNull Callback callback) {
        new Thread(() -> {
            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
            );
            int totalSamples = (SAMPLE_RATE * RECORD_DURATION_MS) / 1000;
            short[] samples = new short[totalSamples];

            AudioRecord recorder = null;
            try {
                recorder = new AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minBuf * 2, 8192)
                );
                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                    callback.onError("Microphone unavailable");
                    return;
                }
                recorder.startRecording();

                int offset = 0;
                while (offset < totalSamples) {
                    int read = recorder.read(samples, offset, Math.min(1024, totalSamples - offset));
                    if (read <= 0) {
                        break;
                    }
                    offset += read;
                }
                recorder.stop();

                VoiceToneResult result = analyzePcmSamples(samples, offset, SAMPLE_RATE);
                if (result == null) {
                    callback.onError("No clear voice detected. Please speak louder for 3 seconds.");
                } else {
                    callback.onResult(result);
                }
            } catch (Exception e) {
                callback.onError(e.getMessage() != null ? e.getMessage() : "Voice recording failed");
            } finally {
                if (recorder != null) {
                    try {
                        recorder.release();
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "VoiceToneRecorder").start();
    }

    public static void analyzeAudioUri(@NonNull Context context,
                                       @NonNull Uri audioUri,
                                       @NonNull Callback callback) {
        new Thread(() -> {
            MediaExtractor extractor = new MediaExtractor();
            MediaCodec decoder = null;
            try {
                extractor.setDataSource(context, audioUri, null);
                int audioTrack = -1;
                MediaFormat format = null;
                for (int i = 0; i < extractor.getTrackCount(); i++) {
                    MediaFormat f = extractor.getTrackFormat(i);
                    String mime = f.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.startsWith("audio/")) {
                        audioTrack = i;
                        format = f;
                        break;
                    }
                }
                if (audioTrack < 0 || format == null) {
                    callback.onError("No audio track found in selected file");
                    return;
                }

                extractor.selectTrack(audioTrack);
                String mime = format.getString(MediaFormat.KEY_MIME);
                int sampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                        ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
                int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                        ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;

                decoder = MediaCodec.createDecoderByType(mime);
                decoder.configure(format, null, null, 0);
                decoder.start();

                int maxSamples = sampleRate * 6; // analyze up to first 6 seconds
                List<Short> monoSamples = new ArrayList<>(Math.min(maxSamples, 160000));
                MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                boolean inputDone = false;
                boolean outputDone = false;

                while (!outputDone && monoSamples.size() < maxSamples) {
                    if (!inputDone) {
                        int inIdx = decoder.dequeueInputBuffer(5000);
                        if (inIdx >= 0) {
                            ByteBuffer inBuf = decoder.getInputBuffer(inIdx);
                            int sampleSize = extractor.readSampleData(inBuf, 0);
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                decoder.queueInputBuffer(inIdx, 0, sampleSize, extractor.getSampleTime(), 0);
                                extractor.advance();
                            }
                        }
                    }

                    int outIdx = decoder.dequeueOutputBuffer(info, 5000);
                    if (outIdx >= 0) {
                        ByteBuffer outBuf = decoder.getOutputBuffer(outIdx);
                        if (outBuf != null && info.size > 0) {
                            outBuf.position(info.offset);
                            outBuf.limit(info.offset + info.size);
                            ByteBuffer le = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN);
                            while (le.remaining() >= 2 * channels && monoSamples.size() < maxSamples) {
                                int sum = 0;
                                for (int c = 0; c < channels; c++) {
                                    sum += le.getShort();
                                }
                                monoSamples.add((short) (sum / channels));
                            }
                        }
                        decoder.releaseOutputBuffer(outIdx, false);
                        if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true;
                        }
                    }
                }

                short[] arr = new short[monoSamples.size()];
                for (int i = 0; i < arr.length; i++) {
                    arr[i] = monoSamples.get(i);
                }
                VoiceToneResult result = analyzePcmSamples(arr, arr.length, sampleRate);
                if (result == null) {
                    callback.onError("Could not detect voice pitch in selected audio");
                } else {
                    callback.onResult(result);
                }
            } catch (Exception e) {
                callback.onError(e.getMessage() != null ? e.getMessage() : "Audio analysis failed");
            } finally {
                if (decoder != null) {
                    try {
                        decoder.stop();
                        decoder.release();
                    } catch (Exception ignored) {
                    }
                }
                extractor.release();
            }
        }, "VoiceToneFileAnalyzer").start();
    }

    private static VoiceToneResult analyzePcmSamples(short[] samples, int length, int sampleRate) {
        if (length < sampleRate / 4) {
            return null;
        }
        int frameSize = Math.max(256, (sampleRate * 40) / 1000); // 40ms window
        int hop = frameSize / 2;
        int minLag = Math.max(1, sampleRate / 320); // max 320 Hz
        int maxLag = Math.min(frameSize - 1, sampleRate / 75); // min 75 Hz

        List<Float> f0List = new ArrayList<>();
        for (int start = 0; start + frameSize <= length; start += hop) {
            double energy = 0;
            for (int i = 0; i < frameSize; i++) {
                double s = samples[start + i] / 32768.0;
                energy += s * s;
            }
            double rms = Math.sqrt(energy / frameSize);
            if (rms < 0.015) {
                continue; // skip silence
            }

            int bestLag = -1;
            double bestCorr = 0.0;
            for (int lag = minLag; lag <= maxLag; lag++) {
                double num = 0;
                double den1 = 0;
                double den2 = 0;
                for (int i = 0; i + lag < frameSize; i++) {
                    double a = samples[start + i];
                    double b = samples[start + i + lag];
                    num += a * b;
                    den1 += a * a;
                    den2 += b * b;
                }
                double denom = Math.sqrt(den1 * den2);
                double corr = denom > 0 ? (num / denom) : 0;
                if (corr > bestCorr) {
                    bestCorr = corr;
                    bestLag = lag;
                }
            }

            if (bestLag > 0 && bestCorr > 0.45) {
                float hz = (float) sampleRate / bestLag;
                f0List.add(hz);
            }
        }

        if (f0List.isEmpty()) {
            return null;
        }
        Collections.sort(f0List);
        float medianHz = f0List.get(f0List.size() / 2);

        // Map natural human F0 (~85-260 Hz) into the natural non-robotic TTS sweet spot (0.88f..1.12f)
        float clampedHz = Math.max(85f, Math.min(260f, medianHz));
        float smoothPitch = 0.88f + ((clampedHz - 85f) / (260f - 85f)) * 0.24f;
        return new VoiceToneResult(medianHz, smoothPitch);
    }
}
