package com.example.automotion;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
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
        } catch (JSONException ignored) { Log.e("RecordingStore", "녹화 JSON 처리 실패", ignored); }
        return entries;
    }

    static synchronized long create(Context context) {
        try {
            JSONArray all = sessions(context);
            long id = System.currentTimeMillis();
            String name = "녹화 " + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA).format(new Date(id));
            all.put(new JSONObject().put("id", id).put("name", name).put("steps", new JSONArray()));
            return prefs(context).edit().putString(SESSIONS, all.toString()).commit() ? id : -1;
        } catch (JSONException e) { Log.e("RecordingStore", "녹화 생성 실패", e); return -1; }
    }

    static synchronized JSONArray steps(Context context, long id) {
        try {
            JSONArray all = sessions(context);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i);
                if (item.getLong("id") == id) return item.getJSONArray("steps");
            }
        } catch (JSONException ignored) { Log.e("RecordingStore", "녹화 JSON 처리 실패", ignored); }
        return new JSONArray();
    }

    static synchronized int[] screenSize(Context context,long id) {
        try {
            JSONArray all=sessions(context);
            for(int i=0;i<all.length();i++) {
                JSONObject item=all.getJSONObject(i);
                if(item.getLong("id")==id)
                    return new int[]{item.optInt("screenWidth",0),item.optInt("screenHeight",0)};
            }
        } catch(JSONException ignored) { Log.e("RecordingStore", "녹화 JSON 처리 실패", ignored); }
        return new int[]{0,0};
    }

    static synchronized String exportJson(Context context, long id) {
        try {
            JSONArray all = sessions(context);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i);
                if (item.getLong("id") == id) return new JSONObject()
                    .put("format", "automotion-recording-v1")
                    .put("name", item.getString("name"))
                    .put("screenWidth",item.optInt("screenWidth",0))
                    .put("screenHeight",item.optInt("screenHeight",0))
                    .put("steps", item.getJSONArray("steps")).toString(2);
            }
        } catch (JSONException ignored) { Log.e("RecordingStore", "녹화 JSON 처리 실패", ignored); }
        return null;
    }

    static synchronized boolean importJson(Context context, String json) {
        try {
            JSONObject imported = new JSONObject(json);
            if (!"automotion-recording-v1".equals(imported.getString("format"))) return false;
            JSONArray steps = imported.getJSONArray("steps");
            if (steps.length() < 1 || steps.length() > 200) return false;
            for (int i = 0; i < steps.length(); i++) {
                JSONObject step = steps.getJSONObject(i);
                if (step.getLong("start") < 0 || step.getLong("duration") < 1) return false;
                JSONArray path = step.getJSONArray("path");
                if (path.length() < 1 || path.length() > 5000) return false;
                for (int j = 0; j < path.length(); j++) {
                    JSONArray point = path.getJSONArray(j);
                    if (point.length() < 3) return false;
                    point.getDouble(0); point.getDouble(1); point.getLong(2);
                }
            }
            JSONArray all = sessions(context);
            long id = System.currentTimeMillis();
            String name = "가져온 녹화 " + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA).format(new Date(id));
            all.put(new JSONObject().put("id", id).put("name", name)
                .put("screenWidth",imported.optInt("screenWidth",0))
                .put("screenHeight",imported.optInt("screenHeight",0)).put("steps", steps));
            return prefs(context).edit().putString(SESSIONS, all.toString()).commit();
        } catch (JSONException e) { Log.e("RecordingStore", "녹화 저장 실패", e); return false; }
    }

    static synchronized List<String> stepLabels(Context context, long id) {
        List<String> labels = new ArrayList<>();
        try {
            JSONArray all = steps(context, id);
            for (int i = 0; i < all.length(); i++) {
                JSONObject step = all.getJSONObject(i);
                JSONArray path = step.getJSONArray("path");
                if (path.length() == 0) { labels.add((i + 1) + ". 빈 동작"); continue; }
                JSONArray a = path.getJSONArray(0);
                JSONArray b = path.getJSONArray(path.length() - 1);
                double distance = Math.hypot(b.getDouble(0) - a.getDouble(0), b.getDouble(1) - a.getDouble(1));
                long seconds = step.getLong("start") / 1000;
                labels.add((i + 1) + ". " + (seconds / 60) + ":" + String.format(Locale.ROOT, "%02d", seconds % 60)
                    + " " + (distance < 10 ? "탭" : "드래그") + " ("
                    + Math.round(a.getDouble(0)) + "," + Math.round(a.getDouble(1)) + ") · "
                    + step.getLong("duration") + "ms");
            }
        } catch (JSONException ignored) { Log.e("RecordingStore", "동작 목록 읽기 실패", ignored); labels.clear(); }
        return labels;
    }

    static synchronized boolean replaceStep(Context context, long id, int index, JSONArray path, long duration) {
        try {
            JSONArray all = sessions(context);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i);
                if (item.getLong("id") != id) continue;
                JSONArray steps = item.getJSONArray("steps");
                if (index < 0 || index >= steps.length() || path.length() == 0) return false;
                JSONObject backup = new JSONObject(item.toString())
                    .put("id", System.currentTimeMillis())
                    .put("name", item.getString("name") + " (교체 전 백업)");
                JSONObject old = steps.getJSONObject(index);
                long difference = duration - old.getLong("duration");
                steps.put(index, new JSONObject().put("start", old.getLong("start"))
                    .put("duration", duration).put("path", path));
                for (int j = index + 1; j < steps.length(); j++) {
                    JSONObject next = steps.getJSONObject(j);
                    next.put("start", next.getLong("start") + difference);
                }
                all.put(backup);
                return prefs(context).edit().putString(SESSIONS, all.toString()).commit();
            }
        } catch (JSONException ignored) { Log.e("RecordingStore", "녹화 JSON 처리 실패", ignored); }
        return false;
    }

    static synchronized boolean saveSteps(Context context, long id, JSONArray steps) {
        return saveSteps(context,id,steps,0,0);
    }

    static synchronized boolean saveSteps(Context context, long id, JSONArray steps, int width, int height) {
        try {
            JSONArray all = sessions(context);
            for (int i = 0; i < all.length(); i++) {
                JSONObject item = all.getJSONObject(i);
                if (item.getLong("id") == id) {
                    item.put("steps", steps);
                    if(width>0 && height>0) { item.put("screenWidth",width); item.put("screenHeight",height); }
                    return prefs(context).edit().putString(SESSIONS, all.toString()).commit();
                }
            }
        } catch (JSONException ignored) { Log.e("RecordingStore", "녹화 JSON 처리 실패", ignored); }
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
        } catch (JSONException ignored) { Log.e("RecordingStore", "녹화 JSON 처리 실패", ignored); }
        return false;
    }
}
