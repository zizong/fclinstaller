/*
 * FCL 一键安装器 —— 一个给 Fold Craft Launcher (FCL) 用的安卓安装器
 * Copyright (C) 2026 zizong
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.zongzi.fclinstaller;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;

public class MainActivity extends Activity {

    private static final String PKG_FCL = "com.tungsten.fcl";
    private static final String PROXY = "https://gh-proxy.com/";
    private static final String API_RELEASE = "https://api.github.com/repos/FCL-Team/FoldCraftLauncher/releases/latest";
    private static final String FALLBACK_VERSION = "1.3.5.4";
    private static final String REPO = "zizong/fclinstaller";
    private static final String LATEST_API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String ACTION_RESULT = "com.zongzi.fclinstaller.INSTALL_RESULT";

    private TextView tvStatus, tvLog, tvInfo;
    private ProgressBar progress;
    private Button btnMain, btnPause, btnOpen, btnUpdate;
    private String updateVersion = null;
    private String updateApkUrl = null;
    private String updateSha = null;
    private boolean installingSelf = false;
    private ScrollView logScroll;
    private LinearLayout root;

    private final ArrayList<String> lines = new ArrayList<String>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean busy = false;
    private boolean downloading = false;
    private volatile boolean stopRequested = false;
    private boolean pendingAfterSettings = false;

    private final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        startActivity(confirm);
                    } catch (Exception e) {
                        log("× 无法打开系统安装界面: " + e);
                    }
                }
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                busy = false;
                if (installingSelf) {
                    installingSelf = false;
                    log("✔ 已更新到 v" + updateVersion);
                    setStatus("更新完成，正在重新打开 App…");
                    updateApkUrl = null;
                    updateVersion = null;
                    refreshUi();
                    ui.postDelayed(new Runnable() {
                        public void run() { relaunchSelf(); }
                    }, 700);
                } else {
                    log("✔ FCL 安装成功");
                    setStatus("安装成功，正在打开 FCL…");
                    refreshUi();
                    ui.postDelayed(new Runnable() {
                        public void run() { launchFcl(); }
                    }, 900);
                }
            } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                log("× 你取消了安装（可以再点一次按钮）");
                setStatus("已取消安装");
                installingSelf = false;
                busy = false;
                refreshUi();
            } else {
                String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                log("× 安装失败 status=" + status + " msg=" + msg);
                setStatus("安装失败，请重试");
                installingSelf = false;
                busy = false;
                refreshUi();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        registerReceiver(installReceiver, new IntentFilter(ACTION_RESULT));
        log("设备 ABI: " + abiSuffix());
        log("FCL 包名: " + PKG_FCL);
        refreshUi();
        checkUpdate();
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(installReceiver); } catch (Exception ignored) { }
        stopRequested = true;   // 退出时让下载线程收尾，保留 .part 供下次续传
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUi();
        if (pendingAfterSettings) {
            if (getPackageManager().canRequestPackageInstalls()) {
                pendingAfterSettings = false;
                File apk = apkFile();
                if (apk.exists() && archiveInfo(apk) != null) {
                    busy = true;
                    refreshUi();
                    beginInstall(apk);
                }
            } else {
                log("尚未开启“允许安装未知应用”，请在设置里打开");
            }
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF5F6F8);
        root.setPadding(dp(18), dp(22), dp(18), dp(16));

        TextView title = new TextView(this);
        title.setText("FCL 一键安装器");
        title.setTextSize(24);
        title.setTextColor(0xFF0D47A1);
        title.setTypeface(null, Typeface.BOLD);

        TextView sub = new TextView(this);
        sub.setText("自动下载 Fold Craft Launcher 并引导安装（Android 8.0+）· 支持断点续传");
        sub.setTextSize(12);
        sub.setTextColor(0xFF666666);
        sub.setPadding(0, dp(4), 0, dp(10));

        tvStatus = new TextView(this);
        tvStatus.setTextSize(17);
        tvStatus.setTextColor(0xFF222222);
        tvStatus.setText("准备就绪");
        tvStatus.setPadding(0, dp(6), 0, dp(6));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgress(0);
        progress.setPadding(0, dp(2), 0, dp(10));

        tvInfo = new TextView(this);
        tvInfo.setTextSize(12);
        tvInfo.setTextColor(0xFF555555);
        tvInfo.setLineSpacing(dp(2), 1f);
        tvInfo.setPadding(0, 0, 0, dp(12));

        btnMain = new Button(this);
        btnMain.setText("一键下载并安装 FCL");
        btnMain.setTextSize(17);
        btnMain.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (busy) return;
                if (installedInfo() != null) {
                    launchFcl();
                    return;
                }
                downloadAndInstall();
            }
        });
        btnMain.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                if (busy) return true;
                log("重新下载：清除已缓存/未完成的文件");
                apkFile().delete();
                partFile().delete();
                metaFile().delete();
                downloadAndInstall();
                return true;
            }
        });

        btnPause = new Button(this);
        btnPause.setText("暂停");
        btnPause.setVisibility(View.GONE);
        btnPause.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (downloading) {
                    stopRequested = true;
                    setStatus("正在暂停下载…");
                    log("… 正在暂停（会保留已下载部分）");
                }
            }
        });

        btnOpen = new Button(this);
        btnOpen.setText("打开 FCL");
        btnOpen.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { launchFcl(); }
        });

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lpMain = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f);
        LinearLayout.LayoutParams lpPause = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams lpOpen = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(btnMain, lpMain);
        row.addView(btnPause, lpPause);
        row.addView(btnOpen, lpOpen);

        TextView hint = new TextView(this);
        hint.setText("提示：下载中可点“暂停”，之后点主按钮会从断点继续（同一版本才有效）；长按主按钮可强制重下。下载完系统会弹安装确认。");
        hint.setTextSize(12);
        hint.setTextColor(0xFF777777);
        hint.setPadding(0, dp(8), 0, dp(8));

        TextView logTitle = new TextView(this);
        logTitle.setText("运行日志");
        logTitle.setTextSize(12);
        logTitle.setTextColor(0xFF888888);

        tvLog = new TextView(this);
        tvLog.setTextSize(11);
        tvLog.setTextColor(0xFF333333);
        tvLog.setTypeface(Typeface.MONOSPACE);
        tvLog.setPadding(dp(8), dp(8), dp(8), dp(8));
        tvLog.setTextIsSelectable(true);
        tvLog.setBackgroundColor(0xFFFFFFFF);

        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(0xFFFFFFFF);
        logScroll.addView(tvLog, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lpLog = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        lpLog.topMargin = dp(4);

        root.addView(title);
        root.addView(sub);
        root.addView(tvStatus);
        root.addView(progress);
        root.addView(tvInfo);
        root.addView(row);

        btnUpdate = new Button(this);
        btnUpdate.setText("发现新版本");
        btnUpdate.setVisibility(View.GONE);
        btnUpdate.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { startSelfUpdate(); }
        });
        LinearLayout.LayoutParams lpUpd = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpUpd.topMargin = dp(6);
        root.addView(btnUpdate, lpUpd);
        root.addView(hint);
        root.addView(logTitle);
        root.addView(logScroll, lpLog);

        setContentView(root);
    }

    private void refreshUi() {
        PackageInfo pi = installedInfo();
        boolean installed = pi != null;

        File part = partFile();
        String[] m = readMeta();
        long total = (m != null) ? parseLongSafe(m[1]) : -1;

        StringBuilder sb = new StringBuilder();
        sb.append("设备 ABI: ").append(abiSuffix());
        sb.append("\n下载源: gh-proxy.com → github.com/FCL-Team/FoldCraftLauncher");
        sb.append("\nFCL 包名: ").append(PKG_FCL);
        if (installed) {
            sb.append("\n已安装版本: ").append(pi.versionName);
        } else {
            sb.append("\n当前状态: 未安装 FCL");
        }
        if (part.exists() && part.length() > 0) {
            sb.append("\n未完成下载: ").append(mb(part.length())).append(" MB");
            if (total > 0) sb.append(" / ").append(mb(total)).append(" MB（").append(part.length() * 100 / total).append("%）");
        }
        tvInfo.setText(sb.toString());

        btnOpen.setEnabled(installed);
        btnOpen.setAlpha(installed ? 1f : 0.4f);

        btnPause.setVisibility(downloading ? View.VISIBLE : View.GONE);
        btnPause.setEnabled(downloading);

        if (btnUpdate != null && updateApkUrl != null) {
            btnUpdate.setVisibility(View.VISIBLE);
            btnUpdate.setEnabled(!busy);
            btnUpdate.setText(installingSelf && downloading
                    ? "正在下载更新…"
                    : "发现新版本 v" + updateVersion + "，点击更新");
        }

        if (downloading) {
            btnMain.setEnabled(false);
            btnMain.setText("正在下载…");
        } else if (busy) {
            btnMain.setEnabled(false);
            btnMain.setText("处理中，请稍候…");
        } else if (installed) {
            btnMain.setEnabled(true);
            btnMain.setText("打开 FCL");
        } else if (apkFile().exists() && archiveInfo(apkFile()) != null) {
            btnMain.setEnabled(true);
            btnMain.setText("安装已下载的 FCL");
        } else if (part.exists() && part.length() > 0) {
            String t = total > 0
                    ? "（已下载 " + (part.length() * 100 / total) + "%）"
                    : "（已下载 " + mb(part.length()) + " MB）";
            btnMain.setEnabled(true);
            btnMain.setText("继续下载 FCL" + t);
        } else {
            btnMain.setEnabled(true);
            btnMain.setText("一键下载并安装 FCL");
        }
    }

    private void setStatus(final String text) {
        ui.post(new Runnable() {
            public void run() { tvStatus.setText(text); }
        });
    }

    private void log(final String s) {
        ui.post(new Runnable() {
            public void run() {
                lines.add(s);
                while (lines.size() > 60) lines.remove(0);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < lines.size(); i++) {
                    sb.append(lines.get(i)).append('\n');
                }
                tvLog.setText(sb.toString());
                logScroll.post(new Runnable() {
                    public void run() { logScroll.fullScroll(View.FOCUS_DOWN); }
                });
            }
        });
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            public void run() { Toast.makeText(MainActivity.this, s, Toast.LENGTH_SHORT).show(); }
        });
    }

    private File apkFile() {
        File dir = new File(getExternalFilesDir(null), "apk");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "fcl.apk");
    }

    private File partFile() {
        return new File(apkFile().getAbsolutePath() + ".part");
    }

    private File metaFile() {
        return new File(apkFile().getAbsolutePath() + ".part.meta");
    }

    /** 续传信息：第1行=下载地址，第2行=总大小，第3行=版本号 */
    private String[] readMeta() {
        File f = metaFile();
        if (!f.exists()) return null;
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
            String url = r.readLine();
            String tot = r.readLine();
            String ver = r.readLine();
            r.close();
            if (url == null) return null;
            return new String[] { url, tot == null ? "-1" : tot, ver == null ? "" : ver };
        } catch (Exception e) {
            return null;
        }
    }

    private void writeMeta(String url, long total, String ver) {
        try {
            FileOutputStream o = new FileOutputStream(metaFile(), false);
            o.write((url + "\n" + total + "\n" + ver + "\n").getBytes("UTF-8"));
            o.close();
        } catch (Exception e) {
            log("× 写入续传信息失败: " + e);
        }
    }

    private long parseLongSafe(String s) {
        if (s == null) return -1;
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return -1; }
    }

    private long parseContentRangeTotal(String cr) {
        if (cr == null) return -1;
        int i = cr.lastIndexOf('/');
        if (i < 0) return -1;
        return parseLongSafe(cr.substring(i + 1));
    }

    private String mb(long bytes) {
        return String.format("%.1f", bytes / 1048576.0);
    }

    private String abiSuffix() {
        String abi = "";
        if (Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0) {
            abi = Build.SUPPORTED_ABIS[0];
        }
        if ("arm64-v8a".equals(abi)) return "arm64-v8a";
        if ("armeabi-v7a".equals(abi) || "armeabi".equals(abi)) return "armeabi-v7a";
        if ("x86_64".equals(abi)) return "x86_64";
        if ("x86".equals(abi)) return "x86";
        return "all";
    }

    private PackageInfo installedInfo() {
        try {
            return getPackageManager().getPackageInfo(PKG_FCL, 0);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private PackageInfo archiveInfo(File apk) {
        try {
            return getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
        } catch (Exception e) {
            return null;
        }
    }

    private void launchFcl() {
        Intent i = getPackageManager().getLaunchIntentForPackage(PKG_FCL);
        if (i == null) {
            toast("未找到 FCL，可能还没安装好");
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            log("× 启动 FCL 失败: " + e);
        }
    }

    private void downloadAndInstall() {
        final File finalApk = apkFile();
        if (finalApk.exists()) {
            PackageInfo cached = archiveInfo(finalApk);
            if (cached != null && PKG_FCL.equals(cached.packageName)) {
                log("发现已缓存的安装包: FCL " + cached.versionName);
                busy = true;
                refreshUi();
                beginInstall(finalApk);
                return;
            }
            finalApk.delete();
        }

        busy = true;
        downloading = true;
        stopRequested = false;
        refreshUi();
        setStatus("正在获取 FCL 最新版本信息…");

        new Thread(new Runnable() {
            public void run() { runDownload(); }
        }).start();
    }

    private void runDownload() {
        try {
            String[] rel = resolveRelease();
            final String ver = rel[0];
            final String url = rel[1];
            log("目标版本: " + ver);
            log("下载地址: " + url);

            File part = partFile();
            File meta = metaFile();
            long existing = 0;
            long total = -1;

            String[] m = readMeta();
            if (part.exists() && part.length() > 0 && m != null && url.equals(m[0])) {
                existing = part.length();
                total = parseLongSafe(m[1]);
                log("发现未完成的下载: " + mb(existing) + " MB"
                        + (total > 0 ? (" / " + mb(total) + " MB") : "") + "，尝试断点续传");
            } else if (part.exists() || meta.exists()) {
                part.delete();
                meta.delete();
                log("清理旧的临时文件（版本已变化或信息缺失）");
            }

            HttpURLConnection conn = open(url);
            if (existing > 0) {
                conn.setRequestProperty("Range", "bytes=" + existing + "-");
            }
            int code = conn.getResponseCode();
            boolean append = false;

            if (existing > 0 && code == 206) {
                append = true;
                long cr = parseContentRangeTotal(conn.getHeaderField("Content-Range"));
                if (cr > 0) total = cr;
                if (total <= existing) total = -1;
                log("服务器支持 Range（206），从 " + mb(existing) + " MB 处继续");
                postProgress(existing, total);
            } else if (code == 200) {
                if (existing > 0) log("服务器返回 200（未按 Range 响应），改为从头下载");
                existing = 0;
                append = false;
                total = conn.getContentLengthLong();
            } else if (code == 416) {
                conn.disconnect();
                part.delete();
                meta.delete();
                log("范围请求被拒（416），临时文件已清除，重新下载");
                runDownload();
                return;
            } else {
                conn.disconnect();
                throw new IllegalStateException("HTTP " + code);
            }

            writeMeta(url, total, ver);

            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(part, append);
            byte[] buf = new byte[65536];
            long done = existing;
            long lastPost = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (stopRequested) {
                    out.flush();
                    out.close();
                    in.close();
                    conn.disconnect();
                    final long kept = part.length();
                    ui.post(new Runnable() {
                        public void run() {
                            busy = false;
                            downloading = false;
                            refreshUi();
                            setStatus("已暂停，保留 " + mb(kept) + " MB 供续传");
                            log("■ 已暂停，临时文件已保留（" + mb(kept) + " MB），点主按钮可继续");
                        }
                    });
                    return;
                }
                out.write(buf, 0, n);
                done += n;
                if (done - lastPost > 512 * 1024) {
                    lastPost = done;
                    postProgress(done, total);
                }
            }
            out.flush();
            out.close();
            in.close();
            conn.disconnect();
            postProgress(done, total);

            if (!part.renameTo(apkFile())) {
                throw new IllegalStateException("无法保存安装包");
            }
            metaFile().delete();

            File finalApk = apkFile();
            PackageInfo pi = archiveInfo(finalApk);
            if (pi == null || !PKG_FCL.equals(pi.packageName)) {
                finalApk.delete();
                throw new IllegalStateException("下载到的文件不是有效的 FCL 安装包");
            }
            final String sha = sha256(finalApk);
            final String sizeMb = mb(finalApk.length());
            ui.post(new Runnable() {
                public void run() {
                    log("✔ 下载完成: FCL " + ver + " (" + sizeMb + " MB)");
                    log("✔ 包名校验通过: " + PKG_FCL);
                    log("SHA-256: " + sha);
                    setStatus("下载完成，正在打开系统安装界面…");
                    progress.setProgress(100);
                    beginInstall(apkFile());
                }
            });
        } catch (final Exception e) {
            ui.post(new Runnable() {
                public void run() {
                    busy = false;
                    downloading = false;
                    refreshUi();
                    setStatus("下载失败，请检查网络后重试");
                    log("× " + e.toString());
                }
            });
        }
    }

    private void postProgress(final long done, final long total) {
        ui.post(new Runnable() {
            public void run() {
                if (total > 0) {
                    int p = (int) (done * 100 / total);
                    if (p > 100) p = 100;
                    progress.setProgress(p);
                    tvStatus.setText("正在下载… " + p + "%  (" + mb(done) + " / " + mb(total) + " MB)");
                } else {
                    progress.setProgress(0);
                    tvStatus.setText("正在下载… " + mb(done) + " MB");
                }
            }
        });
    }

    private HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "FCL-Installer/1.1 (Android)");
        return c;
    }

    private String[] resolveRelease() {
        String abi = abiSuffix();
        try {
            HttpURLConnection c = open(PROXY + API_RELEASE);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            if (c.getResponseCode() == 200) {
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                in.close();
                c.disconnect();

                JSONObject o = new JSONObject(bo.toString("UTF-8"));
                String ver = o.optString("tag_name", FALLBACK_VERSION);
                JSONArray assets = o.optJSONArray("assets");
                String exact = null;
                String all = null;
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String name = a.optString("name");
                        String u = a.optString("browser_download_url");
                        if (TextUtils.isEmpty(u)) continue;
                        if (name.endsWith("-" + abi + ".apk")) {
                            exact = u;
                            break;
                        }
                        if (name.endsWith("-all.apk")) {
                            all = u;
                        }
                    }
                }
                String pick = exact != null ? exact : all;
                if (pick != null) {
                    log("已从 GitHub 获取最新版本: " + ver);
                    return new String[] { ver, PROXY + pick };
                }
            }
        } catch (Exception e) {
            log("线上版本查询失败，使用内置版本号 " + FALLBACK_VERSION);
        }
        String url = PROXY + "https://github.com/FCL-Team/FoldCraftLauncher/releases/download/"
                + FALLBACK_VERSION + "/FCL-release-" + FALLBACK_VERSION + "-" + abi + ".apk";
        return new String[] { FALLBACK_VERSION, url };
    }

    private void beginInstall(final File apk) {
        if (!getPackageManager().canRequestPackageInstalls()) {
            log("需要“允许安装未知应用”权限，正在跳转设置…");
            pendingAfterSettings = true;
            busy = false;
            refreshUi();
            setStatus("请在设置中打开“允许来自此来源的应用”，然后返回");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                log("× 无法跳转设置: " + e);
            }
            return;
        }

        setStatus("正在打开系统安装界面…");
        try {
            PackageManager pm = getPackageManager();
            PackageInstaller installer = pm.getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setSize(apk.length());
            int id = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(id);
            try {
                InputStream in = new FileInputStream(apk);
                OutputStream out = session.openWrite("fcl.apk", 0, apk.length());
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                session.fsync(out);
                out.close();
                in.close();

                // 注意：必须先 commit 再 close（close 之后会话不可再操作）
                Intent result = new Intent(ACTION_RESULT).setPackage(getPackageName());
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) flags |= 0x02000000; // FLAG_MUTABLE
                PendingIntent pi = PendingIntent.getBroadcast(this, id, result, flags);
                session.commit(pi.getIntentSender());
                log("已提交安装会话，等待你在系统界面点“安装”");
            } finally {
                session.close();
            }
        } catch (Exception e) {
            busy = false;
            refreshUi();
            setStatus("无法调起安装");
            log("× " + e.toString());
        }
    }

    private String sha256(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            FileInputStream in = new FileInputStream(f);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            in.close();
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < d.length; i++) {
                sb.append(String.format("%02x", d[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "n/a";
        }
    }
    // ───────────────────────── 自检更新 ─────────────────────────

    private int localVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private String localVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    /** 启动时异步检查本 App 是否有新版本（读本仓库 Release：latest.json + FCL-installer-*.apk） */
    private void checkUpdate() {
        new Thread(new Runnable() {
            public void run() {
                try {
                    HttpURLConnection c = open(PROXY + LATEST_API);
                    c.setRequestProperty("Accept", "application/vnd.github+json");
                    if (c.getResponseCode() != 200) return;
                    JSONObject o = new JSONObject(readAll(c.getInputStream()));
                    c.disconnect();

                    String tag = o.optString("tag_name", "");
                    JSONArray assets = o.optJSONArray("assets");
                    String apkUrl = null;
                    String manifestUrl = null;
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject a = assets.getJSONObject(i);
                            String nm = a.optString("name");
                            String u = a.optString("browser_download_url");
                            if (nm.startsWith("FCL-installer") && nm.endsWith(".apk")) apkUrl = u;
                            else if ("latest.json".equals(nm)) manifestUrl = u;
                        }
                    }
                    if (apkUrl == null) return;

                    int remoteCode = -1;
                    String ver = tag.startsWith("v") ? tag.substring(1) : tag;
                    String sha = null;
                    if (manifestUrl != null) {
                        HttpURLConnection m = open(PROXY + manifestUrl);
                        if (m.getResponseCode() == 200) {
                            JSONObject mo = new JSONObject(readAll(m.getInputStream()));
                            remoteCode = mo.optInt("versionCode", -1);
                            ver = mo.optString("version", ver);
                            sha = mo.optString("sha256", null);
                        }
                        m.disconnect();
                    }
                    log("检查更新: 远端 v" + ver + "(code=" + remoteCode + ") / 本地 v"
                            + localVersionName() + "(code=" + localVersionCode() + ")");

                    if (remoteCode > localVersionCode()) {
                        updateVersion = ver;
                        updateApkUrl = PROXY + apkUrl;
                        updateSha = sha;
                        ui.post(new Runnable() {
                            public void run() { refreshUi(); }
                        });
                        log("发现新版本 v" + ver + "，点上方按钮更新");
                    }
                } catch (Exception ignored) { }
            }
        }).start();
    }

    private void startSelfUpdate() {
        if (busy || updateApkUrl == null) return;
        busy = true;
        downloading = true;
        stopRequested = false;
        installingSelf = true;
        refreshUi();
        setStatus("正在下载新版本 v" + updateVersion + "…");
        new Thread(new Runnable() {
            public void run() { runSelfUpdate(); }
        }).start();
    }

    /** 下载更新包（支持断点续传 + sha256 校验）→ 交系统安装 */
    private void runSelfUpdate() {
        File dir = apkFile().getParentFile();
        final File tmp = new File(dir, "installer-new.apk");
        File part = new File(dir, "installer-new.apk.part");
        try {
            long existing = part.exists() ? part.length() : 0;
            HttpURLConnection c = open(updateApkUrl);
            if (existing > 0) c.setRequestProperty("Range", "bytes=" + existing + "-");
            int code = c.getResponseCode();
            boolean append;
            long total;
            if (existing > 0 && code == 206) {
                append = true;
                total = parseContentRangeTotal(c.getHeaderField("Content-Range"));
                log("更新包支持续传: 从 " + mb(existing) + " MB 继续");
            } else if (code == 200) {
                existing = 0;
                append = false;
                total = c.getContentLengthLong();
            } else if (code == 416) {
                c.disconnect();
                part.delete();
                runSelfUpdate();
                return;
            } else {
                c.disconnect();
                throw new IllegalStateException("HTTP " + code);
            }

            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(part, append);
            byte[] buf = new byte[65536];
            long done = existing;
            long lastPost = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (stopRequested) {
                    out.flush();
                    out.close();
                    in.close();
                    c.disconnect();
                    ui.post(new Runnable() {
                        public void run() {
                            busy = false;
                            downloading = false;
                            installingSelf = false;
                            refreshUi();
                            setStatus("已暂停更新下载");
                            log("■ 更新下载已暂停（已保留断点，再点更新按钮继续）");
                        }
                    });
                    return;
                }
                out.write(buf, 0, n);
                done += n;
                if (done - lastPost > 256 * 1024) {
                    lastPost = done;
                    postProgress(done, total);
                }
            }
            out.flush();
            out.close();
            in.close();
            c.disconnect();
            postProgress(done, total);

            if (!part.renameTo(tmp)) throw new IllegalStateException("无法保存更新包");
            if (updateSha != null) {
                if (!updateSha.equalsIgnoreCase(sha256(tmp))) {
                    tmp.delete();
                    throw new IllegalStateException("更新包 sha256 校验失败");
                }
                log("✔ 更新包 sha256 校验通过");
            }
            PackageInfo pi = archiveInfo(tmp);
            if (pi == null || !getPackageName().equals(pi.packageName)) {
                tmp.delete();
                throw new IllegalStateException("更新包不是本 App");
            }
            ui.post(new Runnable() {
                public void run() {
                    setStatus("下载完成，正在打开系统安装界面…");
                    progress.setProgress(100);
                    beginInstall(tmp);
                }
            });
        } catch (final Exception e) {
            ui.post(new Runnable() {
                public void run() {
                    busy = false;
                    downloading = false;
                    installingSelf = false;
                    refreshUi();
                    setStatus("更新失败，请重试");
                    log("× 更新失败: " + e.toString());
                }
            });
        }
    }

    private void relaunchSelf() {
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            startActivity(i);
        }
        finish();
    }

}
