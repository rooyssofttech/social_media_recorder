package com.socialmedia.recorder.database;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.NonNull;

/**
 * Lightweight SQLite storage for streaming session metadata only.
 * Never persists video files, audio files, stream keys, or OAuth tokens.
 */
public class AppDatabaseHelper extends SQLiteOpenHelper {
    public static final String DATABASE_NAME = "social_media_recorder.db";
    public static final int DATABASE_VERSION = 1;

    public static final String TABLE_HISTORY = "streaming_history";
    public static final String COL_ID = "_id";
    public static final String COL_PLATFORM = "platform";
    public static final String COL_TITLE = "stream_title";
    public static final String COL_STATUS = "status_label";
    public static final String COL_START_TIME = "start_time_ms";
    public static final String COL_END_TIME = "end_time_ms";
    public static final String COL_DURATION_SEC = "duration_sec";
    public static final String COL_RESOLUTION = "resolution";
    public static final String COL_FPS = "fps";
    public static final String COL_AVG_BITRATE = "avg_bitrate_kbps";
    public static final String COL_DROPPED_FRAMES = "dropped_frames";
    public static final String COL_ERROR_MESSAGE = "error_message";

    private static final String CREATE_HISTORY_TABLE =
            "CREATE TABLE " + TABLE_HISTORY + " ("
                    + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + COL_PLATFORM + " TEXT NOT NULL, "
                    + COL_TITLE + " TEXT NOT NULL, "
                    + COL_STATUS + " TEXT NOT NULL, "
                    + COL_START_TIME + " INTEGER NOT NULL, "
                    + COL_END_TIME + " INTEGER NOT NULL, "
                    + COL_DURATION_SEC + " INTEGER NOT NULL, "
                    + COL_RESOLUTION + " TEXT NOT NULL, "
                    + COL_FPS + " INTEGER NOT NULL, "
                    + COL_AVG_BITRATE + " INTEGER NOT NULL, "
                    + COL_DROPPED_FRAMES + " INTEGER NOT NULL, "
                    + COL_ERROR_MESSAGE + " TEXT"
                    + ");";

    public AppDatabaseHelper(@NonNull Context context) {
        super(context.getApplicationContext(), DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL(CREATE_HISTORY_TABLE);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        db.execSQL("DROP TABLE IF EXISTS " + TABLE_HISTORY);
        onCreate(db);
    }
}
