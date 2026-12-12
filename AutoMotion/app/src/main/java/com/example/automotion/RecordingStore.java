package com.example.automotion;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class RecordingStore {
    private static final String PREF = "motion";
    private static final String SESSIONS = "sessions_v2";
    private static final String MIGRATED = "migrated_v2";

    static class Entry {
        final long id;
        final String name;
        final int steps;
        Entry(long id, String name, int steps) { this.id = id; this.name = name; this.steps = steps; }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    private static JSONArray sessions(Context context) throws JSONException {
        SharedPreferences pref = prefs(context);
        JSONArray result = new JSONArray(pref.getString(SESSIONS, "[]"));
        if (!pref.getBoolean(MIGRATED, false)) {
            JSONArray old = new JSONArray(pref.getString("recording", "[]"));
            if (old.length() > 0) result.put(new JSONObject()
                .put("id", 1L).put("name", "기존 녹화")
                .put("steps", old));
            if (!pref.edit().putString(SESSIONS, result.toString()).putBoolean(MIGRATED, true).commit())
                throw new JSONException("기존 녹화를 저장할 수 없습니다.");
        }
        return result;
    }

    static synchronized List<Entry> list(Context context) {
        List<Entry> entries = new ArrayList<>();
        try {
            JSONArray all = sessions(context);
            for (int i = all.length() - 1; i >= 0; i--) {
                JSONObject item = all.getJSONObject(i);
                entries.add(new Entry(item.getLong("id"), item.getString("name"), item.getJSONArray("steps").length()));
            }
        } catch (JSONException ignored) { }
        return entries;
    }

    static synchronized long create(Context context) {
        try {
            JSONArray all = sessions(context);
            long id = System.currentTimeMillis();
            String name = "녹화 " + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA).format(new Date(id));
            all.put(new JSONObject().put("id", id).put("name", name).put("steps", new JSONArray()));
            return prefs(context).edit().putString(SESSIONS, all.toString()).commit() ? id : -1;
        } catch (JSONException e) { return -1; }
    }

    static synchronized JSONArray steps(Context context, long id) {
        try {
            JSONArray all = sessions(context);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i);
                if (item.getLong("id") == id) return item.getJSONArray("steps");
            }
        } catch (JSONException ignored) { }
        return new JSONArray();
    }

    static synchronized boolean saveSteps(Context context, long id, JSONArray steps) {
        try {
            JSONArray all = sessions(context);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i);
                if (item.getLong("id") == id) {
                    item.put("steps", steps);
                    return prefs(context).edit().putString(SESSIONS, all.toString()).commit();
                }
            }
        } catch (JSONException ignored) { }
        return false;
    }

    static synchronized boolean delete(Context context, long id) {
        try {
            JSONArray all = sessions(context);
            for (int i = 0; i < all.length(); i++) {
                if (all.getJSONObject(i).getLong("id") == id) {
                    all.remove(i);
                    return prefs(context).edit().putString(SESSIONS, all.toString()).commit();
                }
            }
        } catch (JSONException ignored) { }
        return false;
    }
}
