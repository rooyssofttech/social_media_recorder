package com.socialmedia.recorder.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.annotation.NonNull;

import com.socialmedia.recorder.models.StreamingPlatform;
import com.socialmedia.recorder.models.StreamingSession;

import java.util.ArrayList;
import java.util.List;

/**
 * Repository for reading, inserting, and clearing lightweight streaming history metadata.
 */
public class StreamingHistoryRepository {
    private final AppDatabaseHelper dbHelper;

    public StreamingHistoryRepository(@NonNull Context context) {
        this.dbHelper = new AppDatabaseHelper(context);
    }

    public long insertSession(@NonNull StreamingSession session) {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        ContentValues cv = new ContentValues();
        cv.put(AppDatabaseHelper.COL_PLATFORM, session.getPlatform().getId());
        cv.put(AppDatabaseHelper.COL_TITLE, session.getStreamTitle());
        cv.put(AppDatabaseHelper.COL_STATUS, session.getStatusLabel());
        cv.put(AppDatabaseHelper.COL_START_TIME, session.getStartTimeMs());
        cv.put(AppDatabaseHelper.COL_END_TIME, session.getEndTimeMs());
        cv.put(AppDatabaseHelper.COL_DURATION_SEC, session.getDurationSeconds());
        cv.put(AppDatabaseHelper.COL_RESOLUTION, session.getResolutionLabel());
        cv.put(AppDatabaseHelper.COL_FPS, session.getFps());
        cv.put(AppDatabaseHelper.COL_AVG_BITRATE, session.getAverageBitrateKbps());
        cv.put(AppDatabaseHelper.COL_DROPPED_FRAMES, session.getDroppedFrames());
        cv.put(AppDatabaseHelper.COL_ERROR_MESSAGE, session.getErrorMessage());
        return db.insert(AppDatabaseHelper.TABLE_HISTORY, null, cv);
    }

    @NonNull
    public List<StreamingSession> getAllSessions() {
        List<StreamingSession> list = new ArrayList<>();
        SQLiteDatabase db = dbHelper.getReadableDatabase();
        try (Cursor cursor = db.query(
                AppDatabaseHelper.TABLE_HISTORY,
                null,
                null,
                null,
                null,
                null,
                AppDatabaseHelper.COL_START_TIME + " DESC")) {
            while (cursor.moveToNext()) {
                StreamingSession session = new StreamingSession();
                session.setId(cursor.getLong(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_ID)));
                session.setPlatform(StreamingPlatform.fromId(
                        cursor.getString(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_PLATFORM))));
                session.setStreamTitle(cursor.getString(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_TITLE)));
                session.setStatusLabel(cursor.getString(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_STATUS)));
                session.setStartTimeMs(cursor.getLong(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_START_TIME)));
                session.setEndTimeMs(cursor.getLong(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_END_TIME)));
                session.setDurationSeconds(cursor.getLong(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_DURATION_SEC)));
                session.setResolutionLabel(cursor.getString(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_RESOLUTION)));
                session.setFps(cursor.getInt(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_FPS)));
                session.setAverageBitrateKbps(cursor.getInt(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_AVG_BITRATE)));
                session.setDroppedFrames(cursor.getLong(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_DROPPED_FRAMES)));
                session.setErrorMessage(cursor.getString(cursor.getColumnIndexOrThrow(AppDatabaseHelper.COL_ERROR_MESSAGE)));
                list.add(session);
            }
        }
        return list;
    }

    public void clearAllHistory() {
        SQLiteDatabase db = dbHelper.getWritableDatabase();
        db.delete(AppDatabaseHelper.TABLE_HISTORY, null, null);
    }
}
