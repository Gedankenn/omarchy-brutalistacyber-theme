package br.brutalistacyber.usage;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final int BG = Color.parseColor("#090A0C");
    private static final int SLAB = Color.parseColor("#131518");
    private static final int SLAB2 = Color.parseColor("#1B1E24");
    private static final int RULE = Color.parseColor("#313640");
    private static final int RULE_HI = Color.parseColor("#5C6370");
    private static final int BONE = Color.parseColor("#EAE8E0");
    private static final int ASH = Color.parseColor("#9298A2");
    private static final int SIG_RED = Color.parseColor("#FF2E44");
    private static final int LIME = Color.parseColor("#B6FF2E");
    private static final int CYAN = Color.parseColor("#00E5FF");

    private TextView permStatusView;
    private TextView svcStatusView;
    private TextView summaryView;
    private TextView hintView;
    private View restrictedBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        int pad = dp(18);
        root.setPadding(pad, dp(42), pad, dp(28));

        // Header
        TextView title = mono("BRUTALISTACYBER // USAGE BRIDGE", 15, BONE, true);
        root.addView(title);
        TextView sub = mono("Coletor local de horas reais (UsageStatsManager) para o omalauncher", 11, ASH, false);
        sub.setPadding(0, dp(4), 0, dp(14));
        root.addView(sub);

        // Status Card
        LinearLayout card = slabBox(SLAB, RULE_HI);
        permStatusView = mono("PERMISSÃO: VERIFICANDO…", 13, BONE, true);
        svcStatusView = mono("PONTE LOCAL: VERIFICANDO…", 12, ASH, false);
        svcStatusView.setPadding(0, dp(6), 0, 0);
        card.addView(permStatusView);
        card.addView(svcStatusView);
        root.addView(card, lpMargin(0, 0, 0, 14));

        // Hint for Android 13+ restricted setting
        hintView = mono(
                "PASSO A PASSO:\n"
                        + "1) Toque em PERMITIR ACESSO A DADOS DE USO e ative BrutalistUsage.\n"
                        + "2) Se o Android mostrar 'Configuração restrita', toque em INFO DO APP abaixo › menu ⋮ (canto superior) › Permitir configurações restritas, depois volte ao passo 1.",
                11, ASH, false);
        hintView.setBackground(borderBg(SLAB2, RULE));
        hintView.setPadding(dp(12), dp(10), dp(12), dp(10));
        root.addView(hintView, lpMargin(0, 0, 0, 14));

        // Buttons
        root.addView(actionButton("1. PERMITIR ACESSO A DADOS DE USO ↗", BONE, BG, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
                }
            }
        }), lpMargin(0, 0, 0, 10));

        restrictedBtn = actionButton("INFO DO APP (DESBLOQUEAR CONFIG. RESTRITA) ↗", SLAB2, BONE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        });
        root.addView(restrictedBtn, lpMargin(0, 0, 0, 10));

        root.addView(actionButton("2. INICIAR / ATUALIZAR PONTE LOCAL", SIG_RED, BONE, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ensureNotifPermission();
                startBridge();
                refreshUi();
            }
        }), lpMargin(0, 0, 0, 16));

        // Live preview card
        LinearLayout prevCard = slabBox(SLAB, RULE);
        TextView prevTitle = mono("PRÉVIA AO VIVO // TEMPO DE USO HOJE", 11, CYAN, true);
        prevTitle.setPadding(0, 0, 0, dp(8));
        prevCard.addView(prevTitle);
        summaryView = mono("Aguardando permissão…", 12, BONE, false);
        prevCard.addView(summaryView);
        root.addView(prevCard, lpMargin(0, 0, 0, 14));

        scroll.addView(root);
        setContentView(scroll);
        ensureNotifPermission();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (UsageCollector.hasUsagePermission(this)) {
            startBridge();
        }
        refreshUi();
    }

    private void ensureNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101);
            }
        }
    }

    private void startBridge() {
        Intent svc = new Intent(this, UsageBridgeService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svc);
        } else {
            startService(svc);
        }
    }

    private void refreshUi() {
        final boolean granted = UsageCollector.hasUsagePermission(this);
        permStatusView.setText(granted ? "PERMISSÃO: ATIVA ●" : "PERMISSÃO: PENDENTE ■");
        permStatusView.setTextColor(granted ? LIME : SIG_RED);
        hintView.setVisibility(granted ? View.GONE : View.VISIBLE);
        restrictedBtn.setVisibility(granted ? View.GONE : View.VISIBLE);

        boolean up = UsageBridgeService.isRunning();
        svcStatusView.setText(up
                ? "PONTE LOCAL: ONLINE (127.0.0.1:" + UsageBridgeService.PORT + ")"
                : "PONTE LOCAL: PARADA — toque no botão 2");
        svcStatusView.setTextColor(up ? CYAN : ASH);

        if (!granted) {
            summaryView.setText("Conceda 'Acesso a dados de uso' acima para liberar as horas reais por app no omalauncher.");
            return;
        }

        summaryView.setText("Lendo UsageStatsManager…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final JSONObject data = UsageCollector.collect(MainActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        boolean svcUp = UsageBridgeService.isRunning();
                        svcStatusView.setText(svcUp
                                ? "PONTE LOCAL: ONLINE (127.0.0.1:" + UsageBridgeService.PORT + ")"
                                : "PONTE LOCAL: PARADA — toque no botão 2");
                        svcStatusView.setTextColor(svcUp ? CYAN : ASH);
                        summaryView.setText(formatPreview(data));
                    }
                });
            }
        }).start();
    }

    private String formatPreview(JSONObject data) {
        long todaySec = data.optLong("todaySec", 0L);
        StringBuilder sb = new StringBuilder();
        sb.append("TOTAL HOJE: ").append(fmtDur(todaySec)).append("\n\n");
        JSONArray days = data.optJSONArray("days");
        if (days != null && days.length() > 0) {
            JSONObject today = days.optJSONObject(days.length() - 1);
            JSONArray apps = today != null ? today.optJSONArray("apps") : null;
            if (apps != null && apps.length() > 0) {
                int lim = Math.min(8, apps.length());
                for (int i = 0; i < lim; i++) {
                    JSONObject a = apps.optJSONObject(i);
                    if (a == null) continue;
                    sb.append(String.format("%02d. %-18s %s\n",
                            i + 1,
                            clip(a.optString("name", "?"), 18),
                            fmtDur(a.optLong("sec", 0L))));
                }
            } else {
                sb.append("Nenhum tempo registrado hoje ainda.");
            }
        }
        return sb.toString().trim();
    }

    private static String clip(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n - 1) + "…";
    }

    private static String fmtDur(long sec) {
        if (sec < 60) return sec + "s";
        long mins = sec / 60;
        long hrs = mins / 60;
        long remM = mins % 60;
        if (hrs > 0) return hrs + "h " + remM + "m";
        return mins + "m";
    }

    private TextView mono(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL);
        return tv;
    }

    private TextView actionButton(String label, int bg, int fg, View.OnClickListener listener) {
        TextView b = mono(label, 12, fg, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(borderBg(bg, RULE_HI));
        b.setPadding(dp(12), dp(14), dp(12), dp(14));
        b.setOnClickListener(listener);
        return b;
    }

    private LinearLayout slabBox(int bg, int stroke) {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setBackground(borderBg(bg, stroke));
        int p = dp(14);
        ll.setPadding(p, p, p, p);
        return ll;
    }

    private GradientDrawable borderBg(int bg, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bg);
        gd.setStroke(dp(1), stroke);
        return gd;
    }

    private LinearLayout.LayoutParams lpMargin(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
