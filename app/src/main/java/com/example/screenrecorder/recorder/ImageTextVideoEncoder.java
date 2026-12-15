package com.example.screenrecorder.recorder;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Movie;
import android.graphics.Paint;
import android.graphics.RectF;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Converts an image (static/GIF) or short video + text into a fixed-resolution MP4 video
 * using the user's own voice tone (pitch & speed), optional burned-in captions,
 * and smooth GIF-like animated motion.
 */
public class ImageTextVideoEncoder {

    private static final String TAG = "ImageTextVideoEncoder";

    public static final int VOICE_FEMALE = 0;
    public static final int VOICE_MALE = 1;

    public static final int LANG_EN_IN = 0;
    public static final int LANG_HI_IN = 1;

    public static final int ANIM_ZOOM_PAN = 0;
    public static final int ANIM_PULSE = 1;
    public static final int ANIM_BOUNCE = 2;

    public static final int RES_PORTRAIT_9_16 = 0;
    public static final int RES_LANDSCAPE_16_9 = 1;
    public static final int RES_SQUARE_1_1 = 2;

    public static final int STYLE_INFO = 0;
    public static final int STYLE_NEWS = 1;
    public static final int STYLE_SONG = 2;
    public static final int STYLE_STORY = 3;

    private static final int FPS = 24;
    private static final int VIDEO_BITRATE = 3_000_000;
    private static final int AUDIO_BITRATE = 128_000;
    private static final long MIN_DURATION_US = 2_500_000L;
    private static final long TAIL_PADDING_US = 450_000L;

    public interface Callback {
        void onProgress(int percent, @NonNull String status);

        void onSuccess(@NonNull Uri outputUri, @NonNull String displayName);

        void onError(@NonNull String message);
    }

    @NonNull
    public static int[] getResolutionForPreset(int resPreset) {
        if (resPreset == RES_LANDSCAPE_16_9) {
            return new int[]{1280, 720};
        }
        if (resPreset == RES_SQUARE_1_1) {
            return new int[]{720, 720};
        }
        return new int[]{720, 1280};
    }

    @NonNull
    public static Locale getLocaleForLanguage(int langCode) {
        if (langCode == LANG_HI_IN) {
            return new Locale("hi", "IN");
        }
        return new Locale("en", "IN");
    }

    public static void configureTtsVoice(@NonNull TextToSpeech tts, int langCode, int voiceGender) {
        float pitch = (voiceGender == VOICE_MALE) ? 0.80f : 1.18f;
        configureTtsWithCustomTone(tts, langCode, pitch, 0.98f);
    }

    public static void configureTtsWithStyle(@NonNull TextToSpeech tts,
                                             int langCode,
                                             float customPitch,
                                             float customSpeed,
                                             int speakingStyle) {
        float pitchMult = 1.0f;
        float speedMult = 1.0f;
        if (speakingStyle == STYLE_NEWS) {
            pitchMult = 0.97f;
            speedMult = 1.06f;
        } else if (speakingStyle == STYLE_SONG) {
            pitchMult = 1.06f;
            speedMult = 0.94f;
        } else if (speakingStyle == STYLE_STORY) {
            pitchMult = 1.02f;
            speedMult = 0.91f;
        }
        configureTtsWithCustomTone(tts, langCode, customPitch * pitchMult, customSpeed * speedMult);
    }

    public static void configureTtsWithCustomTone(@NonNull TextToSpeech tts,
                                                  int langCode,
                                                  float customPitch,
                                                  float customSpeed) {
        Locale targetLocale = getLocaleForLanguage(langCode);
        int langRes = tts.setLanguage(targetLocale);
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            if (langCode == LANG_EN_IN) {
                tts.setLanguage(Locale.ENGLISH);
            }
        }

        int preferredGender = (customPitch < 0.98f) ? VOICE_MALE : VOICE_FEMALE;
        Voice bestVoice = findBestNaturalVoice(tts, targetLocale, preferredGender);
        if (bestVoice != null) {
            tts.setVoice(bestVoice);
        }
        // Keep pitch in the natural human sweet spot (0.88..1.12) to avoid robotic vocoder artifacts
        float naturalPitch = Math.max(0.88f, Math.min(1.12f, customPitch));
        float naturalSpeed = Math.max(0.82f, Math.min(1.15f, customSpeed));
        tts.setPitch(naturalPitch);
        tts.setSpeechRate(naturalSpeed);
    }

    @Nullable
    private static Voice findBestNaturalVoice(@NonNull TextToSpeech tts,
                                              @NonNull Locale locale,
                                              int voiceGender) {
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices == null || voices.isEmpty()) {
                return null;
            }
            String targetLang = locale.getLanguage().toLowerCase(Locale.US);
            String targetCountry = locale.getCountry().toLowerCase(Locale.US);

            Voice bestVoice = null;
            int bestScore = Integer.MIN_VALUE;

            for (Voice v : voices) {
                if (v == null) {
                    continue;
                }
                Locale vLoc = v.getLocale();
                if (vLoc == null || !vLoc.getLanguage().equalsIgnoreCase(targetLang)) {
                    continue;
                }
                int score = 0;
                if (!targetCountry.isEmpty() && targetCountry.equalsIgnoreCase(vLoc.getCountry())) {
                    score += 100;
                }

                String name = v.getName() != null ? v.getName().toLowerCase(Locale.US) : "";
                Set<String> features = v.getFeatures();
                String featStr = features != null ? features.toString().toLowerCase(Locale.US) : "";

                boolean looksMale = (name.contains("male") && !name.contains("female"))
                        || name.contains("-m-") || name.contains("_m_")
                        || name.contains("iom") || name.contains("tpd")
                        || name.contains("-end-") || name.contains("-hid-")
                        || name.contains("-cfn-") || name.contains("-cfd-")
                        || name.contains("#male")
                        || (featStr.contains("male") && !featStr.contains("female"));

                boolean looksFemale = name.contains("female")
                        || name.contains("-f-") || name.contains("_f_")
                        || name.contains("sfg") || name.contains("iob") || name.contains("tpf")
                        || name.contains("-enc-") || name.contains("-ene-")
                        || name.contains("-hia-") || name.contains("-hie-")
                        || name.contains("-ahp-")
                        || name.contains("#female")
                        || featStr.contains("female");

                if ((voiceGender == VOICE_MALE && looksMale) || (voiceGender == VOICE_FEMALE && looksFemale)) {
                    score += 60;
                } else if ((voiceGender == VOICE_MALE && looksFemale) || (voiceGender == VOICE_FEMALE && looksMale)) {
                    score -= 30;
                }

                if (v.getQuality() >= Voice.QUALITY_VERY_HIGH) {
                    score += 55;
                } else if (v.getQuality() >= Voice.QUALITY_HIGH) {
                    score += 40;
                } else if (v.getQuality() <= Voice.QUALITY_LOW) {
                    score -= 25;
                }

                // Prefer neural/natural voices even if network, with slight tie-breaker for local
                if (!v.isNetworkConnectionRequired()) {
                    score += 8;
                }

                if (score > bestScore) {
                    bestScore = score;
                    bestVoice = v;
                }
            }
            return bestVoice;
        } catch (Exception e) {
            return null;
        }
    }

    @NonNull
    public static String formatNaturalSpeechText(@NonNull String raw) {
        return formatSpeechTextForStyle(raw, STYLE_INFO);
    }

    @NonNull
    public static String formatSpeechTextForStyle(@NonNull String raw, int speakingStyle) {
        String cleaned = raw.trim()
                .replaceAll("([,.!?;])([^\\s])", "$1 $2")
                .replaceAll("\\s{2,}", " ");
        if (speakingStyle == STYLE_SONG) {
            // Add rhythmic phrasing pauses between clauses/lines for musical cadence
            return cleaned.replaceAll("\\n+", ", ... ").replaceAll(",", ", ");
        } else if (speakingStyle == STYLE_STORY) {
            return cleaned.replaceAll("\\.\\s+", "... ").replaceAll("\\n+", "... ");
        } else if (speakingStyle == STYLE_NEWS) {
            return cleaned.replaceAll("\\n+", ". ");
        }
        return cleaned;
    }

    public static void generateVideo(@NonNull Context context,
                                     @NonNull Uri mediaUri,
                                     boolean isInputVideo,
                                     @NonNull String text,
                                     int langCode,
                                     float customPitch,
                                     float customSpeed,
                                     int speakingStyle,
                                     int animStyle,
                                     int resolutionPreset,
                                     boolean showCaptions,
                                     @NonNull Callback callback) {
        new Thread(() -> {
            File wavFile = new File(context.getCacheDir(), "tts_" + UUID.randomUUID() + ".wav");
            File tempMp4 = new File(context.getCacheDir(), "img_txt_" + UUID.randomUUID() + ".mp4");
            VideoLoopReader videoLoopReader = null;
            Bitmap sourceBitmap = null;
            try {
                callback.onProgress(5, "Synthesizing warm storyteller voice...");
                String naturalText = formatSpeechTextForStyle(text, speakingStyle);
                WavData wav = synthesizeUnlimitedTextToPcm(context, naturalText, langCode, customPitch, customSpeed, speakingStyle);

                callback.onProgress(22, "Adding high-bass warmth & background audio...");
                smoothVoicePcm(wav.pcmData, wav.sampleRate, wav.channels, speakingStyle == STYLE_SONG);
                long audioDurationUs = wav.getDurationUs();
                long totalDurationUs = Math.max(MIN_DURATION_US, audioDurationUs + TAIL_PADDING_US);

                int[] outSize = getResolutionForPreset(resolutionPreset);
                int outW = outSize[0];
                int outH = outSize[1];

                Movie gifMovie = null;
                if (isInputVideo) {
                    videoLoopReader = new VideoLoopReader(context, mediaUri);
                } else {
                    byte[] imageBytes = readAllBytes(context, mediaUri);
                    if (imageBytes == null || imageBytes.length == 0) {
                        throw new IOException("Unable to read selected image");
                    }
                    gifMovie = Movie.decodeByteArray(imageBytes, 0, imageBytes.length);
                    Bitmap rawBitmap = decodeSampledBitmap(imageBytes, outW, outH);
                    if (rawBitmap == null && (gifMovie == null || gifMovie.width() <= 0)) {
                        throw new IOException("Unsupported or corrupted image");
                    }
                    if (rawBitmap != null) {
                        sourceBitmap = preScaleBitmapForOutput(rawBitmap, outW, outH);
                        if (sourceBitmap != rawBitmap) {
                            rawBitmap.recycle();
                        }
                    }
                }

                List<String> captionChunks = showCaptions ? splitCaptionChunks(text) : null;

                callback.onProgress(35, "Encoding video (" + outW + "×" + outH + ")...");
                encodeVideoAndAudio(
                        tempMp4.getAbsolutePath(),
                        outW,
                        outH,
                        totalDurationUs,
                        sourceBitmap,
                        gifMovie,
                        videoLoopReader,
                        animStyle,
                        captionChunks,
                        wav,
                        percent -> callback.onProgress(35 + (percent * 55 / 100), "Encoding video (" + percent + "%)...")
                );

                callback.onProgress(94, "Saving video to gallery...");
                String displayName = "ScreenRec_TextVid_"
                        + new SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(new Date())
                        + ".mp4";
                Uri savedUri = saveMp4ToMediaStore(context, tempMp4, displayName);
                if (savedUri == null) {
                    throw new IOException("Failed to save video to MediaStore");
                }

                callback.onProgress(100, "Done");
                callback.onSuccess(savedUri, displayName);
            } catch (Exception e) {
                Log.e(TAG, "Video generation failed", e);
                callback.onError(e.getMessage() != null ? e.getMessage() : "Video generation failed");
            } finally {
                if (videoLoopReader != null) {
                    videoLoopReader.release();
                }
                if (sourceBitmap != null && !sourceBitmap.isRecycled()) {
                    sourceBitmap.recycle();
                }
                //noinspection ResultOfMethodCallIgnored
                wavFile.delete();
                //noinspection ResultOfMethodCallIgnored
                tempMp4.delete();
            }
        }, "ImageTextVideoEncoder").start();
    }

    private static Bitmap preScaleBitmapForOutput(@NonNull Bitmap raw, int outW, int outH) {
        int maxTarget = Math.max(outW, outH) * 3 / 2;
        int w = raw.getWidth();
        int h = raw.getHeight();
        if (w <= maxTarget && h <= maxTarget) {
            return raw;
        }
        float scale = Math.min((float) maxTarget / w, (float) maxTarget / h);
        int nw = Math.max(2, Math.round(w * scale));
        int nh = Math.max(2, Math.round(h * scale));
        return Bitmap.createScaledBitmap(raw, nw, nh, true);
    }

    private static List<String> splitCaptionChunks(@NonNull String text) {
        String[] words = text.trim().split("\\s+");
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String w : words) {
            if (current.length() > 0 && (current.length() + w.length() + 1) > 42) {
                chunks.add(current.toString());
                current.setLength(0);
            }
            if (current.length() > 0) {
                current.append(' ');
            }
            current.append(w);
        }
        if (current.length() > 0) {
            chunks.add(current.toString());
        }
        return chunks;
    }

    private static WavData synthesizeUnlimitedTextToPcm(@NonNull Context context,
                                                        @NonNull String text,
                                                        int langCode,
                                                        float customPitch,
                                                        float customSpeed,
                                                        int speakingStyle) throws Exception {
        List<String> chunks = splitTextForTts(text, 3200);
        CountDownLatch initLatch = new CountDownLatch(1);
        AtomicBoolean initOk = new AtomicBoolean(false);
        final TextToSpeech[] ttsHolder = new TextToSpeech[1];

        ttsHolder[0] = new TextToSpeech(context.getApplicationContext(), status -> {
            initOk.set(status == TextToSpeech.SUCCESS);
            initLatch.countDown();
        });

        if (!initLatch.await(10, TimeUnit.SECONDS) || !initOk.get()) {
            ttsHolder[0].shutdown();
            throw new IOException("Text-to-Speech engine unavailable");
        }

        TextToSpeech tts = ttsHolder[0];
        ByteArrayOutputStream combinedPcm = new ByteArrayOutputStream();
        int sampleRate = 22050;
        int channels = 1;
        int bitsPerSample = 16;

        try {
            configureTtsWithStyle(tts, langCode, customPitch, customSpeed, speakingStyle);
            for (String chunk : chunks) {
                File chunkWav = new File(context.getCacheDir(), "tts_chunk_" + UUID.randomUUID() + ".wav");
                try {
                    CountDownLatch synthLatch = new CountDownLatch(1);
                    AtomicBoolean synthOk = new AtomicBoolean(false);
                    String utteranceId = UUID.randomUUID().toString();

                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override
                        public void onStart(String uid) {
                        }

                        @Override
                        public void onDone(String uid) {
                            if (utteranceId.equals(uid)) {
                                synthOk.set(true);
                                synthLatch.countDown();
                            }
                        }

                        @Override
                        public void onError(String uid) {
                            if (utteranceId.equals(uid)) {
                                synthOk.set(false);
                                synthLatch.countDown();
                            }
                        }
                    });

                    Bundle params = new Bundle();
                    int res = tts.synthesizeToFile(chunk, params, chunkWav, utteranceId);
                    if (res != TextToSpeech.SUCCESS) {
                        throw new IOException("TTS synthesizeToFile failed");
                    }
                    if (!synthLatch.await(90, TimeUnit.SECONDS) || !synthOk.get() || !chunkWav.exists() || chunkWav.length() < 44) {
                        throw new IOException("Speech synthesis timed out or failed");
                    }
                    WavData part = readWavFile(chunkWav);
                    sampleRate = part.sampleRate;
                    channels = part.channels;
                    bitsPerSample = part.bitsPerSample;
                    combinedPcm.write(part.pcmData);
                } finally {
                    //noinspection ResultOfMethodCallIgnored
                    chunkWav.delete();
                }
            }
        } finally {
            tts.shutdown();
        }
        return new WavData(sampleRate, channels, bitsPerSample, combinedPcm.toByteArray());
    }

    private static List<String> splitTextForTts(@NonNull String text, int maxChunkLen) {
        List<String> out = new ArrayList<>();
        if (text.length() <= maxChunkLen) {
            out.add(text);
            return out;
        }
        String[] sentences = text.split("(?<=[.!?\\n])\\s+");
        StringBuilder cur = new StringBuilder();
        for (String s : sentences) {
            if (cur.length() > 0 && cur.length() + s.length() + 1 > maxChunkLen) {
                out.add(cur.toString());
                cur.setLength(0);
            }
            if (s.length() > maxChunkLen) {
                for (int i = 0; i < s.length(); i += maxChunkLen) {
                    out.add(s.substring(i, Math.min(s.length(), i + maxChunkLen)));
                }
            } else {
                if (cur.length() > 0) cur.append(' ');
                cur.append(s);
            }
        }
        if (cur.length() > 0) {
            out.add(cur.toString());
        }
        return out;
    }

    private interface ProgressListener {
        void onPercent(int percent);
    }

    private static void encodeVideoAndAudio(@NonNull String outputPath,
                                            int width,
                                            int height,
                                            long totalDurationUs,
                                            @Nullable Bitmap sourceBitmap,
                                            @Nullable Movie gifMovie,
                                            @Nullable VideoLoopReader videoLoopReader,
                                            int animStyle,
                                            @Nullable List<String> captionChunks,
                                            @NonNull WavData wav,
                                            @NonNull ProgressListener progressListener) throws IOException {
        MediaMuxer muxer = new MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        MediaCodec videoCodec = null;
        MediaCodec audioCodec = null;
        boolean muxerStarted = false;

        try {
            MediaFormat videoFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
            videoFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            videoFormat.setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BITRATE);
            videoFormat.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
            videoFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            videoCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            videoCodec.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            videoCodec.start();

            MediaFormat audioFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    wav.sampleRate,
                    wav.channels
            );
            audioFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            audioFormat.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE);
            audioFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

            audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            audioCodec.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            audioCodec.start();

            int videoTrackIndex = -1;
            int audioTrackIndex = -1;

            MediaCodec.BufferInfo videoInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo audioInfo = new MediaCodec.BufferInfo();

            int totalFrames = (int) Math.max(1, (totalDurationUs * FPS) / 1_000_000L);
            int frameIndex = 0;
            boolean videoInputDone = false;
            boolean videoOutputDone = false;

            int audioByteOffset = 0;
            int bytesPerSampleFrame = wav.channels * (wav.bitsPerSample / 8);
            long totalSamplesEncoded = 0;
            boolean audioInputDone = false;
            boolean audioOutputDone = false;

            Bitmap frameBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            Canvas frameCanvas = new Canvas(frameBitmap);
            int[] argbPixels = new int[width * height];
            Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            bgPaint.setAlpha(90);

            TextPaint captionPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            captionPaint.setColor(Color.WHITE);
            captionPaint.setTextSize(width * 0.042f);
            captionPaint.setFakeBoldText(true);
            Paint captionBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            captionBgPaint.setColor(0xAA000000);

            int lastReportedPercent = -1;

            while (!videoOutputDone || !audioOutputDone) {
                if (!videoInputDone) {
                    int inIdx = videoCodec.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        if (frameIndex >= totalFrames) {
                            videoCodec.queueInputBuffer(inIdx, 0, 0, totalDurationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            videoInputDone = true;
                        } else {
                            long ptsUs = (frameIndex * 1_000_000L) / FPS;
                            if (videoLoopReader != null) {
                                Bitmap videoFrame = videoLoopReader.getFrameAtLoopedTime(ptsUs);
                                renderCoverAndFitFrame(frameCanvas, width, height, videoFrame, bitmapPaint, bgPaint);
                            } else {
                                renderAnimatedFrame(
                                        frameCanvas,
                                        width,
                                        height,
                                        frameIndex,
                                        totalFrames,
                                        ptsUs,
                                        sourceBitmap,
                                        gifMovie,
                                        animStyle,
                                        bitmapPaint,
                                        bgPaint
                                );
                            }
                            if (captionChunks != null && !captionChunks.isEmpty()) {
                                int chunkIdx = Math.min(captionChunks.size() - 1,
                                        (int) ((frameIndex * (long) captionChunks.size()) / totalFrames));
                                drawCaptionOverlay(frameCanvas, width, height, captionChunks.get(chunkIdx),
                                        captionPaint, captionBgPaint);
                            }

                            Image inputImage = videoCodec.getInputImage(inIdx);
                            if (inputImage != null) {
                                fillYuvImageFromBitmap(frameBitmap, argbPixels, inputImage);
                                videoCodec.queueInputBuffer(inIdx, 0, 0, ptsUs, 0);
                            } else {
                                ByteBuffer buf = videoCodec.getInputBuffer(inIdx);
                                int yuvSize = writeNv12ToBuffer(frameBitmap, argbPixels, buf, width, height);
                                videoCodec.queueInputBuffer(inIdx, 0, yuvSize, ptsUs, 0);
                            }
                            frameIndex++;
                            int pct = (frameIndex * 100) / totalFrames;
                            if (pct != lastReportedPercent && pct % 5 == 0) {
                                lastReportedPercent = pct;
                                progressListener.onPercent(pct);
                            }
                        }
                    }
                }

                if (!audioInputDone) {
                    int inIdx = audioCodec.dequeueInputBuffer(5000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = audioCodec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            inBuf.clear();
                            if (audioByteOffset >= wav.pcmData.length) {
                                long ptsUs = (totalSamplesEncoded * 1_000_000L) / wav.sampleRate;
                                audioCodec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                audioInputDone = true;
                            } else {
                                int chunkSize = Math.min(inBuf.remaining(), wav.pcmData.length - audioByteOffset);
                                chunkSize = (chunkSize / bytesPerSampleFrame) * bytesPerSampleFrame;
                                if (chunkSize <= 0) {
                                    long ptsUs = (totalSamplesEncoded * 1_000_000L) / wav.sampleRate;
                                    audioCodec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                    audioInputDone = true;
                                } else {
                                    inBuf.put(wav.pcmData, audioByteOffset, chunkSize);
                                    long ptsUs = (totalSamplesEncoded * 1_000_000L) / wav.sampleRate;
                                    audioByteOffset += chunkSize;
                                    totalSamplesEncoded += (chunkSize / bytesPerSampleFrame);
                                    audioCodec.queueInputBuffer(inIdx, 0, chunkSize, ptsUs, 0);
                                }
                            }
                        }
                    }
                }

                if (!videoOutputDone) {
                    int outIdx = videoCodec.dequeueOutputBuffer(videoInfo, 5000);
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (videoTrackIndex < 0) {
                            videoTrackIndex = muxer.addTrack(videoCodec.getOutputFormat());
                            if (audioTrackIndex >= 0 && !muxerStarted) {
                                muxer.start();
                                muxerStarted = true;
                            }
                        }
                    } else if (outIdx >= 0) {
                        ByteBuffer outBuf = videoCodec.getOutputBuffer(outIdx);
                        if ((videoInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            videoInfo.size = 0;
                        }
                        if (videoInfo.size > 0 && outBuf != null && muxerStarted) {
                            outBuf.position(videoInfo.offset);
                            outBuf.limit(videoInfo.offset + videoInfo.size);
                            muxer.writeSampleData(videoTrackIndex, outBuf, videoInfo);
                        }
                        videoCodec.releaseOutputBuffer(outIdx, false);
                        if ((videoInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            videoOutputDone = true;
                        }
                    }
                }

                if (!audioOutputDone) {
                    int outIdx = audioCodec.dequeueOutputBuffer(audioInfo, 5000);
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (audioTrackIndex < 0) {
                            audioTrackIndex = muxer.addTrack(audioCodec.getOutputFormat());
                            if (videoTrackIndex >= 0 && !muxerStarted) {
                                muxer.start();
                                muxerStarted = true;
                            }
                        }
                    } else if (outIdx >= 0) {
                        ByteBuffer outBuf = audioCodec.getOutputBuffer(outIdx);
                        if ((audioInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                            audioInfo.size = 0;
                        }
                        if (audioInfo.size > 0 && outBuf != null && muxerStarted) {
                            outBuf.position(audioInfo.offset);
                            outBuf.limit(audioInfo.offset + audioInfo.size);
                            muxer.writeSampleData(audioTrackIndex, outBuf, audioInfo);
                        }
                        audioCodec.releaseOutputBuffer(outIdx, false);
                        if ((audioInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            audioOutputDone = true;
                        }
                    }
                }
            }

            frameBitmap.recycle();
        } finally {
            if (videoCodec != null) {
                try {
                    videoCodec.stop();
                    videoCodec.release();
                } catch (Exception ignored) {
                }
            }
            if (audioCodec != null) {
                try {
                    audioCodec.stop();
                    audioCodec.release();
                } catch (Exception ignored) {
                }
            }
            try {
                if (muxerStarted) {
                    muxer.stop();
                }
                muxer.release();
            } catch (Exception ignored) {
            }
        }
    }

    private static void drawCaptionOverlay(@NonNull Canvas canvas,
                                           int canvasW,
                                           int canvasH,
                                           @NonNull String caption,
                                           @NonNull TextPaint textPaint,
                                           @NonNull Paint bgPaint) {
        int maxTextW = (int) (canvasW * 0.84f);
        StaticLayout layout = StaticLayout.Builder.obtain(caption, 0, caption.length(), textPaint, maxTextW)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .build();

        float padH = 18f;
        float padV = 12f;
        float boxW = maxTextW + padH * 2f;
        float boxH = layout.getHeight() + padV * 2f;
        float left = (canvasW - boxW) * 0.5f;
        float bottom = canvasH - (canvasH * 0.06f);
        float top = bottom - boxH;

        RectF rect = new RectF(left, top, left + boxW, bottom);
        canvas.drawRoundRect(rect, 18f, 18f, bgPaint);

        canvas.save();
        canvas.translate((canvasW - maxTextW) * 0.5f, top + padV);
        layout.draw(canvas);
        canvas.restore();
    }

    private static void renderCoverAndFitFrame(@NonNull Canvas canvas,
                                               int canvasW,
                                               int canvasH,
                                               @Nullable Bitmap frame,
                                               @NonNull Paint fgPaint,
                                               @NonNull Paint bgPaint) {
        canvas.drawColor(Color.BLACK);
        if (frame == null) {
            return;
        }
        int bw = frame.getWidth();
        int bh = frame.getHeight();
        float coverScale = Math.max((float) canvasW / bw, (float) canvasH / bh) * 1.05f;
        Matrix bgMatrix = new Matrix();
        bgMatrix.postScale(coverScale, coverScale);
        bgMatrix.postTranslate((canvasW - bw * coverScale) * 0.5f, (canvasH - bh * coverScale) * 0.5f);
        canvas.drawBitmap(frame, bgMatrix, bgPaint);

        float fgScale = Math.min((float) canvasW / bw, (float) canvasH / bh);
        Matrix fgMatrix = new Matrix();
        fgMatrix.postScale(fgScale, fgScale);
        fgMatrix.postTranslate((canvasW - bw * fgScale) * 0.5f, (canvasH - bh * fgScale) * 0.5f);
        canvas.drawBitmap(frame, fgMatrix, fgPaint);
    }

    public static void renderAnimatedFrame(@NonNull Canvas canvas,
                                           int canvasW,
                                           int canvasH,
                                           int frameIndex,
                                           int totalFrames,
                                           long ptsUs,
                                           @Nullable Bitmap sourceBitmap,
                                           @Nullable Movie gifMovie,
                                           int animStyle,
                                           @NonNull Paint fgPaint,
                                           @NonNull Paint bgPaint) {
        canvas.drawColor(Color.BLACK);

        double t = (double) frameIndex / Math.max(1, totalFrames);
        double cycle = Math.sin(t * Math.PI * 2.0);
        double cycle2 = Math.cos(t * Math.PI * 2.0);

        float scaleBoost;
        float offsetX = 0f;
        float offsetY = 0f;

        if (animStyle == ANIM_PULSE) {
            scaleBoost = 1.05f + 0.06f * (float) ((Math.sin(t * Math.PI * 4.0) + 1.0) * 0.5);
        } else if (animStyle == ANIM_BOUNCE) {
            scaleBoost = 1.10f;
            offsetX = (float) (canvasW * 0.025 * cycle);
            offsetY = (float) (canvasH * 0.025 * Math.abs(cycle2));
        } else {
            scaleBoost = 1.04f + 0.10f * (float) ((1.0 - Math.cos(t * Math.PI * 2.0)) * 0.5);
            offsetX = (float) (canvasW * 0.02 * cycle);
            offsetY = (float) (canvasH * 0.015 * cycle2);
        }

        if (gifMovie != null && gifMovie.width() > 0 && gifMovie.height() > 0) {
            int movieDur = Math.max(100, gifMovie.duration());
            int relTime = (int) ((ptsUs / 1000L) % movieDur);
            gifMovie.setTime(relTime);

            float fitScale = Math.min((float) canvasW / gifMovie.width(), (float) canvasH / gifMovie.height()) * scaleBoost;
            float drawW = gifMovie.width() * fitScale;
            float drawH = gifMovie.height() * fitScale;
            float dx = (canvasW - drawW) * 0.5f + offsetX;
            float dy = (canvasH - drawH) * 0.5f + offsetY;

            canvas.save();
            canvas.translate(dx, dy);
            canvas.scale(fitScale, fitScale);
            gifMovie.draw(canvas, 0, 0);
            canvas.restore();
            return;
        }

        if (sourceBitmap == null) {
            return;
        }

        int bw = sourceBitmap.getWidth();
        int bh = sourceBitmap.getHeight();

        float coverScale = Math.max((float) canvasW / bw, (float) canvasH / bh) * 1.08f;
        Matrix bgMatrix = new Matrix();
        bgMatrix.postScale(coverScale, coverScale);
        bgMatrix.postTranslate((canvasW - bw * coverScale) * 0.5f, (canvasH - bh * coverScale) * 0.5f);
        canvas.drawBitmap(sourceBitmap, bgMatrix, bgPaint);

        float fgScale = Math.min((float) canvasW / bw, (float) canvasH / bh) * scaleBoost;
        Matrix fgMatrix = new Matrix();
        fgMatrix.postScale(fgScale, fgScale);
        fgMatrix.postTranslate(
                (canvasW - bw * fgScale) * 0.5f + offsetX,
                (canvasH - bh * fgScale) * 0.5f + offsetY
        );
        canvas.drawBitmap(sourceBitmap, fgMatrix, fgPaint);
    }

    private static final class VideoLoopReader {
        final long durationUs;
        private final MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        private Bitmap lastFrame;
        private long lastLoopedMs = -1000L;

        VideoLoopReader(@NonNull Context context, @NonNull Uri videoUri) throws IOException {
            try {
                retriever.setDataSource(context, videoUri);
                String dStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
                long durMs = dStr != null ? Long.parseLong(dStr) : 2000L;
                this.durationUs = Math.max(200_000L, durMs * 1000L);
            } catch (Exception e) {
                release();
                throw new IOException("Unable to read selected short video", e);
            }
        }

        @Nullable
        Bitmap getFrameAtLoopedTime(long ptsUs) {
            long loopedUs = ptsUs % durationUs;
            long loopedMs = loopedUs / 1000L;
            if (lastFrame != null && Math.abs(loopedMs - lastLoopedMs) < 35L) {
                return lastFrame;
            }
            Bitmap bmp = retriever.getFrameAtTime(loopedUs, MediaMetadataRetriever.OPTION_CLOSEST);
            if (bmp != null) {
                if (lastFrame != null && lastFrame != bmp) {
                    lastFrame.recycle();
                }
                lastFrame = bmp;
                lastLoopedMs = loopedMs;
            }
            return lastFrame;
        }

        void release() {
            if (lastFrame != null) {
                lastFrame.recycle();
                lastFrame = null;
            }
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    private static void fillYuvImageFromBitmap(@NonNull Bitmap bitmap,
                                               @NonNull int[] argb,
                                               @NonNull Image image) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        bitmap.getPixels(argb, 0, width, 0, 0, width, height);

        Image.Plane[] planes = image.getPlanes();
        ByteBuffer yBuf = planes[0].getBuffer();
        ByteBuffer uBuf = planes[1].getBuffer();
        ByteBuffer vBuf = planes[2].getBuffer();

        int yRowStride = planes[0].getRowStride();
        int yPixelStride = planes[0].getPixelStride();
        int uRowStride = planes[1].getRowStride();
        int uPixelStride = planes[1].getPixelStride();
        int vRowStride = planes[2].getRowStride();
        int vPixelStride = planes[2].getPixelStride();

        for (int j = 0; j < height; j++) {
            int yRowOffset = j * yRowStride;
            int uvRow = j >> 1;
            int uRowOffset = uvRow * uRowStride;
            int vRowOffset = uvRow * vRowStride;

            for (int i = 0; i < width; i++) {
                int c = argb[j * width + i];
                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;

                int y = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                yBuf.put(yRowOffset + i * yPixelStride, (byte) Math.max(0, Math.min(255, y)));

                if ((j & 1) == 0 && (i & 1) == 0) {
                    int u = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                    int v = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                    int uvCol = i >> 1;
                    uBuf.put(uRowOffset + uvCol * uPixelStride, (byte) Math.max(0, Math.min(255, u)));
                    vBuf.put(vRowOffset + uvCol * vPixelStride, (byte) Math.max(0, Math.min(255, v)));
                }
            }
        }
    }

    private static int writeNv12ToBuffer(@NonNull Bitmap bitmap,
                                         @NonNull int[] argb,
                                         @Nullable ByteBuffer out,
                                         int width,
                                         int height) {
        if (out == null) {
            return 0;
        }
        out.clear();
        bitmap.getPixels(argb, 0, width, 0, 0, width, height);
        int frameSize = width * height;
        int chromaOffset = frameSize;
        for (int j = 0; j < height; j++) {
            for (int i = 0; i < width; i++) {
                int c = argb[j * width + i];
                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;
                int y = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                out.put(j * width + i, (byte) Math.max(0, Math.min(255, y)));
                if ((j & 1) == 0 && (i & 1) == 0) {
                    int u = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                    int v = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                    int idx = chromaOffset + (j >> 1) * width + i;
                    out.put(idx, (byte) Math.max(0, Math.min(255, u)));
                    out.put(idx + 1, (byte) Math.max(0, Math.min(255, v)));
                }
            }
        }
        int total = frameSize + frameSize / 2;
        out.limit(total);
        return total;
    }

    @Nullable
    private static byte[] readAllBytes(@NonNull Context context, @NonNull Uri uri) {
        try (InputStream is = context.getContentResolver().openInputStream(uri)) {
            if (is == null) {
                return null;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    @Nullable
    private static Bitmap decodeSampledBitmap(@NonNull byte[] data, int maxW, int maxH) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        int sample = 1;
        while ((opts.outWidth / sample) > maxW * 2 || (opts.outHeight / sample) > maxH * 2) {
            sample *= 2;
        }
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    @Nullable
    private static Uri saveMp4ToMediaStore(@NonNull Context context,
                                           @NonNull File mp4File,
                                           @NonNull String displayName) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ScreenRecorder");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);

        Uri uri = context.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            return null;
        }
        try (OutputStream os = context.getContentResolver().openOutputStream(uri);
             InputStream is = new FileInputStream(mp4File)) {
            if (os == null) {
                return null;
            }
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) != -1) {
                os.write(buf, 0, n);
            }
            values.clear();
            values.put(MediaStore.Video.Media.IS_PENDING, 0);
            context.getContentResolver().update(uri, values, null, null);
            return uri;
        } catch (Exception e) {
            context.getContentResolver().delete(uri, null, null);
            return null;
        }
    }

    /**
     * Applies high-bass warmth boost, de-harshing low-pass filter, default background ambient music,
     * fade-in/out, and soft normalization so the voice sounds rich, human, and story-like.
     */
    private static void smoothVoicePcm(@NonNull byte[] pcmBytes,
                                       int sampleRate,
                                       int channels,
                                       boolean addSongBacking) {
        if (pcmBytes.length < 4 || sampleRate <= 0 || channels <= 0) {
            return;
        }
        int totalSamples = pcmBytes.length / 2;
        short[] samples = new short[totalSamples];
        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples);

        double dt = 1.0 / sampleRate;
        // 5.2 kHz de-harshing filter to remove metallic TTS sibilance
        double rcHigh = 1.0 / (2.0 * Math.PI * 5200.0);
        double alphaHigh = dt / (rcHigh + dt);
        // 190 Hz low-pass shelf for rich, high-bass human warmth
        double rcBass = 1.0 / (2.0 * Math.PI * 190.0);
        double alphaBass = dt / (rcBass + dt);

        int peak = 1;
        for (int ch = 0; ch < channels; ch++) {
            double prevHigh = samples[ch];
            double prevBass = samples[ch];
            for (int i = ch; i < totalSamples; i += channels) {
                prevHigh = prevHigh + alphaHigh * (samples[i] - prevHigh);
                prevBass = prevBass + alphaBass * (prevHigh - prevBass);
                // Add +45% bass shelf warmth
                int warmed = (int) Math.round(prevHigh + prevBass * 0.45);
                samples[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, warmed));
                int abs = Math.abs(samples[i]);
                if (abs > peak) {
                    peak = abs;
                }
            }
        }

        double gain = (peak > 100) ? Math.min(2.2, (32767.0 * 0.80) / peak) : 1.0;
        int fadeFrames = Math.min(totalSamples / (channels * 2), (sampleRate * 15) / 1000);
        int totalFrames = totalSamples / channels;

        // Mix default background ambient audio (stronger in Song mode, subtle in Story/Info/News)
        float bgVol = addSongBacking ? 0.35f : 0.16f;
        short[] bgAmbient = DefaultAudioGenerator.generateAmbientLoop(totalFrames, sampleRate, channels, bgVol);

        for (int f = 0; f < totalFrames; f++) {
            double env = 1.0;
            if (fadeFrames > 0) {
                if (f < fadeFrames) {
                    env = (double) f / fadeFrames;
                } else if (f >= totalFrames - fadeFrames) {
                    env = (double) (totalFrames - 1 - f) / fadeFrames;
                }
            }
            for (int ch = 0; ch < channels; ch++) {
                int idx = f * channels + ch;
                int bg = (idx < bgAmbient.length) ? bgAmbient[idx] : 0;
                int val = (int) Math.round((samples[idx] * gain + bg) * env);
                samples[idx] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, val));
            }
        }

        ByteBuffer.wrap(pcmBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples);
    }

    private static WavData readWavFile(@NonNull File wavFile) throws IOException {
        try (FileInputStream fis = new FileInputStream(wavFile)) {
            byte[] all = new byte[(int) wavFile.length()];
            int readTotal = 0;
            while (readTotal < all.length) {
                int r = fis.read(all, readTotal, all.length - readTotal);
                if (r < 0) {
                    break;
                }
                readTotal += r;
            }
            if (readTotal < 44) {
                throw new IOException("Invalid WAV file");
            }
            ByteBuffer bb = ByteBuffer.wrap(all, 0, readTotal).order(ByteOrder.LITTLE_ENDIAN);
            int channels = 1;
            int sampleRate = 22050;
            int bitsPerSample = 16;
            int dataOffset = -1;
            int dataSize = 0;

            int pos = 12;
            while (pos + 8 <= readTotal) {
                String chunkId = new String(all, pos, 4);
                int chunkSize = bb.getInt(pos + 4);
                int chunkDataPos = pos + 8;
                if ("fmt ".equals(chunkId) && chunkDataPos + 16 <= readTotal) {
                    channels = bb.getShort(chunkDataPos + 2) & 0xFFFF;
                    sampleRate = bb.getInt(chunkDataPos + 4);
                    bitsPerSample = bb.getShort(chunkDataPos + 14) & 0xFFFF;
                } else if ("data".equals(chunkId)) {
                    dataOffset = chunkDataPos;
                    dataSize = Math.min(chunkSize, readTotal - chunkDataPos);
                    break;
                }
                pos = chunkDataPos + chunkSize + (chunkSize & 1);
            }

            if (dataOffset < 0 || dataSize <= 0) {
                throw new IOException("No audio data in synthesized WAV");
            }
            byte[] pcm = new byte[dataSize];
            System.arraycopy(all, dataOffset, pcm, 0, dataSize);
            return new WavData(sampleRate, channels, bitsPerSample, pcm);
        }
    }

    private static final class WavData {
        final int sampleRate;
        final int channels;
        final int bitsPerSample;
        final byte[] pcmData;

        WavData(int sampleRate, int channels, int bitsPerSample, byte[] pcmData) {
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.bitsPerSample = bitsPerSample;
            this.pcmData = pcmData;
        }

        long getDurationUs() {
            int bytesPerSec = sampleRate * channels * (bitsPerSample / 8);
            if (bytesPerSec <= 0) {
                return 0L;
            }
            return (pcmData.length * 1_000_000L) / bytesPerSec;
        }
    }
}
