package br.brutalistacyber.usage;

import android.Manifest;
import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.PowerManager;
import android.os.Process;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class UsageCollector {
    private static final int DAYS = 14;
    private static final long MAX_SINGLE_INTERVAL_MS = 6L * 3600L * 1000L;
    private static final long MAX_OPEN_TAIL_MS = 3L * 3600L * 1000L;

    public static boolean hasUsagePermission(Context ctx) {
        AppOpsManager appOps = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) return false;
        int mode;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            mode = appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    ctx.getPackageName());
        } else {
            mode = appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    ctx.getPackageName());
        }
        if (mode == AppOpsManager.MODE_DEFAULT) {
            return ctx.checkCallingOrSelfPermission(Manifest.permission.PACKAGE_USAGE_STATS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private static Map<String, String> buildLaunchableApps(Context ctx) {
        Map<String, String> map = new HashMap<>();
        PackageManager pm = ctx.getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = pm.queryIntentActivities(intent, 0);
        if (list != null) {
            for (ResolveInfo ri : list) {
                if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                    String pkg = ri.activityInfo.packageName;
                    CharSequence lbl = ri.loadLabel(pm);
                    String name = (lbl != null && lbl.length() > 0) ? lbl.toString().trim() : pkg;
                    if (!map.containsKey(pkg)) {
                        map.put(pkg, name);
                    }
                }
            }
        }
        return map;
    }

    private static Set<String> buildExcludedPackages(Context ctx) {
        Set<String> excluded = new HashSet<>();
        excluded.add(ctx.getPackageName());
        excluded.add("com.android.systemui");
        excluded.add("android");
        excluded.add("com.google.android.permissioncontroller");
        excluded.add("com.android.permissioncontroller");
        excluded.add("com.android.packageinstaller");
        excluded.add("com.google.android.packageinstaller");

        PackageManager pm = ctx.getPackageManager();
        Intent homeIntent = new Intent(Intent.ACTION_MAIN);
        homeIntent.addCategory(Intent.CATEGORY_HOME);
        List<ResolveInfo> homes = pm.queryIntentActivities(homeIntent, 0);
        if (homes != null) {
            for (ResolveInfo ri : homes) {
                if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                    excluded.add(ri.activityInfo.packageName);
                }
            }
        }
        return excluded;
    }

    public static JSONObject collect(Context ctx) {
        JSONObject root = new JSONObject();
        long nowMs = System.currentTimeMillis();
        boolean granted = hasUsagePermission(ctx);
        try {
            root.put("granted", granted);
            root.put("stamp", nowMs / 1000L);
            if (!granted) {
                root.put("todaySec", 0);
                root.put("weekTotalSec", 0);
                root.put("weekAvgSec", 0);
                root.put("days", new JSONArray());
                root.put("weekApps", new JSONArray());
                return root;
            }

            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) {
                root.put("granted", false);
                root.put("error", "UsageStatsManager unavailable");
                return root;
            }

            Map<String, String> launchable = buildLaunchableApps(ctx);
            Set<String> excluded = buildExcludedPackages(ctx);

            SimpleDateFormat dayFmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0);
            cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0);
            cal.set(Calendar.MILLISECOND, 0);
            cal.add(Calendar.DAY_OF_YEAR, -(DAYS - 1));

            String[] dayKeys = new String[DAYS];
            long[] dayStarts = new long[DAYS];
            long[] dayEnds = new long[DAYS];
            Map<String, Integer> dayIndex = new HashMap<>();

            for (int i = 0; i < DAYS; i++) {
                dayStarts[i] = cal.getTimeInMillis();
                dayKeys[i] = dayFmt.format(new Date(dayStarts[i]));
                dayIndex.put(dayKeys[i], i);
                cal.add(Calendar.DAY_OF_YEAR, 1);
                dayEnds[i] = Math.min(cal.getTimeInMillis(), nowMs);
            }

            // Per-day storage: pkg -> ms, pkg -> opens, hour(0..23) -> (pkg -> ms)
            @SuppressWarnings("unchecked")
            Map<String, Long>[] dayPkgMs = new HashMap[DAYS];
            @SuppressWarnings("unchecked")
            Map<String, Integer>[] dayPkgOpens = new HashMap[DAYS];
            @SuppressWarnings("unchecked")
            Map<String, Long>[][] dayHourPkgMs = new HashMap[DAYS][24];
            for (int i = 0; i < DAYS; i++) {
                dayPkgMs[i] = new HashMap<>();
                dayPkgOpens[i] = new HashMap<>();
                for (int h = 0; h < 24; h++) {
                    dayHourPkgMs[i][h] = new HashMap<>();
                }
            }

            UsageEvents events = usm.queryEvents(dayStarts[0], nowMs);
            UsageEvents.Event ev = new UsageEvents.Event();
            String activePkg = null;
            long activeStart = 0L;
            Calendar splitCal = Calendar.getInstance();

            if (events != null) {
                while (events.hasNextEvent()) {
                    events.getNextEvent(ev);
                    int type = ev.getEventType();
                    String pkg = ev.getPackageName();
                    long ts = ev.getTimeStamp();

                    if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                        if (activePkg != null && !activePkg.equals(pkg)) {
                            recordInterval(activePkg, activeStart, ts, launchable, excluded,
                                    dayFmt, dayIndex, splitCal, dayPkgMs, dayHourPkgMs);
                        }
                        if (activePkg == null || !activePkg.equals(pkg)) {
                            activePkg = pkg;
                            activeStart = ts;
                            if (pkg != null && !excluded.contains(pkg) && launchable.containsKey(pkg)) {
                                Integer di = dayIndex.get(dayFmt.format(new Date(ts)));
                                if (di != null) {
                                    Integer prev = dayPkgOpens[di].get(pkg);
                                    dayPkgOpens[di].put(pkg, (prev == null ? 0 : prev) + 1);
                                }
                            }
                        }
                    } else if (type == UsageEvents.Event.ACTIVITY_PAUSED
                            || type == UsageEvents.Event.ACTIVITY_STOPPED) {
                        if (activePkg != null && activePkg.equals(pkg)) {
                            recordInterval(activePkg, activeStart, ts, launchable, excluded,
                                    dayFmt, dayIndex, splitCal, dayPkgMs, dayHourPkgMs);
                            activePkg = null;
                        }
                    } else if (type == UsageEvents.Event.SCREEN_NON_INTERACTIVE
                            || type == UsageEvents.Event.KEYGUARD_SHOWN
                            || type == UsageEvents.Event.DEVICE_SHUTDOWN) {
                        if (activePkg != null) {
                            recordInterval(activePkg, activeStart, ts, launchable, excluded,
                                    dayFmt, dayIndex, splitCal, dayPkgMs, dayHourPkgMs);
                            activePkg = null;
                        }
                    }
                }
            }

            // Close currently open app if screen is currently interactive
            PowerManager pmgr = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            boolean screenOn = pmgr == null || pmgr.isInteractive();
            if (activePkg != null && screenOn && nowMs > activeStart && (nowMs - activeStart) <= MAX_OPEN_TAIL_MS) {
                recordInterval(activePkg, activeStart, nowMs, launchable, excluded,
                        dayFmt, dayIndex, splitCal, dayPkgMs, dayHourPkgMs);
            }

            // Fallback to INTERVAL_DAILY for older days where Android pruned detailed raw events
            for (int i = 0; i < DAYS - 1; i++) {
                if (dayPkgMs[i].isEmpty() && dayEnds[i] > dayStarts[i]) {
                    List<UsageStats> stats = usm.queryUsageStats(
                            UsageStatsManager.INTERVAL_DAILY, dayStarts[i], dayEnds[i]);
                    if (stats != null) {
                        long mid = dayStarts[i] + (dayEnds[i] - dayStarts[i]) / 2L;
                        for (UsageStats st : stats) {
                            String pkg = st.getPackageName();
                            long fg = st.getTotalTimeInForeground();
                            if (pkg == null || fg <= 0 || excluded.contains(pkg) || !launchable.containsKey(pkg)) {
                                continue;
                            }
                            long lastUsed = st.getLastTimeUsed();
                            if (lastUsed >= dayStarts[i] && lastUsed <= dayEnds[i] + 3600_000L
                                    && st.getFirstTimeStamp() <= mid) {
                                Long prev = dayPkgMs[i].get(pkg);
                                dayPkgMs[i].put(pkg, (prev == null ? 0L : prev) + fg);
                            }
                        }
                    }
                }
            }

            // Build 7-day aggregates and 14-day JSON array
            Map<String, Long> weekPkgMs = new HashMap<>();
            Map<String, Integer> weekPkgOpens = new HashMap<>();
            long weekTotalSec = 0L;
            int weekActiveDays = 0;
            long todaySec = 0L;

            JSONArray daysArr = new JSONArray();
            for (int i = 0; i < DAYS; i++) {
                JSONObject dayObj = new JSONObject();
                dayObj.put("date", dayKeys[i]);

                long dayTotalSec = 0L;
                List<Map.Entry<String, Long>> entries = new ArrayList<>(dayPkgMs[i].entrySet());
                Collections.sort(entries, new Comparator<Map.Entry<String, Long>>() {
                    @Override
                    public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) {
                        return Long.compare(b.getValue(), a.getValue());
                    }
                });

                JSONArray appsArr = new JSONArray();
                for (Map.Entry<String, Long> e : entries) {
                    String pkg = e.getKey();
                    long sec = e.getValue() / 1000L;
                    Integer op = dayPkgOpens[i].get(pkg);
                    int opens = op == null ? 0 : op;
                    if (sec <= 0 && opens <= 0) continue;
                    dayTotalSec += sec;

                    if (i >= DAYS - 7) {
                        Long wp = weekPkgMs.get(pkg);
                        weekPkgMs.put(pkg, (wp == null ? 0L : wp) + e.getValue());
                        Integer wo = weekPkgOpens.get(pkg);
                        weekPkgOpens.put(pkg, (wo == null ? 0 : wo) + opens);
                    }

                    if (appsArr.length() < 20) {
                        JSONObject aObj = new JSONObject();
                        aObj.put("pkg", pkg);
                        aObj.put("name", resolveName(launchable, pkg));
                        aObj.put("sec", sec);
                        aObj.put("opens", opens);
                        appsArr.put(aObj);
                    }
                }

                if (i == DAYS - 1) {
                    todaySec = dayTotalSec;
                }
                if (i >= DAYS - 7 && dayTotalSec > 0) {
                    weekTotalSec += dayTotalSec;
                    weekActiveDays++;
                }

                // Hourly map (only non-zero hours/apps, values in seconds)
                JSONObject hoursObj = new JSONObject();
                for (int h = 0; h < 24; h++) {
                    if (dayHourPkgMs[i][h].isEmpty()) continue;
                    JSONObject hMap = new JSONObject();
                    for (Map.Entry<String, Long> he : dayHourPkgMs[i][h].entrySet()) {
                        long sec = Math.max(1L, Math.round(he.getValue() / 1000.0));
                        String name = resolveName(launchable, he.getKey());
                        long existing = hMap.optLong(name, 0L);
                        hMap.put(name, existing + sec);
                    }
                    if (hMap.length() > 0) {
                        hoursObj.put("h" + h, hMap);
                    }
                }

                dayObj.put("totalSec", dayTotalSec);
                dayObj.put("apps", appsArr);
                dayObj.put("hours", hoursObj);
                daysArr.put(dayObj);
            }

            List<Map.Entry<String, Long>> weekEntries = new ArrayList<>(weekPkgMs.entrySet());
            Collections.sort(weekEntries, new Comparator<Map.Entry<String, Long>>() {
                @Override
                public int compare(Map.Entry<String, Long> a, Map.Entry<String, Long> b) {
                    return Long.compare(b.getValue(), a.getValue());
                }
            });
            JSONArray weekAppsArr = new JSONArray();
            for (Map.Entry<String, Long> e : weekEntries) {
                long sec = e.getValue() / 1000L;
                if (sec <= 0) continue;
                JSONObject aObj = new JSONObject();
                aObj.put("pkg", e.getKey());
                aObj.put("name", resolveName(launchable, e.getKey()));
                aObj.put("sec", sec);
                Integer wo = weekPkgOpens.get(e.getKey());
                aObj.put("opens", wo == null ? 0 : wo);
                weekAppsArr.put(aObj);
                if (weekAppsArr.length() >= 20) break;
            }

            root.put("todaySec", todaySec);
            root.put("weekTotalSec", weekTotalSec);
            root.put("weekAvgSec", weekActiveDays > 0 ? (weekTotalSec / weekActiveDays) : 0L);
            root.put("days", daysArr);
            root.put("weekApps", weekAppsArr);
        } catch (Exception e) {
            try {
                root.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
            } catch (Exception ignored) {
            }
        }
        return root;
    }

    private static String resolveName(Map<String, String> launchable, String pkg) {
        String n = launchable.get(pkg);
        return (n != null && !n.isEmpty()) ? n : pkg;
    }

    private static void recordInterval(
            String pkg,
            long startMs,
            long endMs,
            Map<String, String> launchable,
            Set<String> excluded,
            SimpleDateFormat dayFmt,
            Map<String, Integer> dayIndex,
            Calendar splitCal,
            Map<String, Long>[] dayPkgMs,
            Map<String, Long>[][] dayHourPkgMs) {
        if (pkg == null || endMs <= startMs) return;
        if (endMs - startMs > MAX_SINGLE_INTERVAL_MS) return;
        if (excluded.contains(pkg) || !launchable.containsKey(pkg)) return;

        long cur = startMs;
        while (cur < endMs) {
            splitCal.setTimeInMillis(cur);
            int hour = splitCal.get(Calendar.HOUR_OF_DAY);
            String dKey = dayFmt.format(splitCal.getTime());
            splitCal.set(Calendar.MINUTE, 0);
            splitCal.set(Calendar.SECOND, 0);
            splitCal.set(Calendar.MILLISECOND, 0);
            splitCal.add(Calendar.HOUR_OF_DAY, 1);
            long nextBoundary = splitCal.getTimeInMillis();
            long segEnd = Math.min(endMs, nextBoundary);
            long dur = segEnd - cur;

            if (dur > 0) {
                Integer di = dayIndex.get(dKey);
                if (di != null && hour >= 0 && hour < 24) {
                    Long prevDay = dayPkgMs[di].get(pkg);
                    dayPkgMs[di].put(pkg, (prevDay == null ? 0L : prevDay) + dur);

                    Long prevHr = dayHourPkgMs[di][hour].get(pkg);
                    dayHourPkgMs[di][hour].put(pkg, (prevHr == null ? 0L : prevHr) + dur);
                }
            }
            cur = segEnd;
        }
    }
}
