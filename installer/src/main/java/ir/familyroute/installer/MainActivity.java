package ir.familyroute.installer;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {
    private static final String APK_URL =
            "https://github.com/arshya-dotcom/FamilyRoute/releases/latest/download/FamilyRoute.apk";
    private static final String MAIN_PACKAGE = "ir.familyroute.route";
    private static final String OLD_PACKAGE = "ir.familyroute.app";

    private TextView statusText;
    private Button installButton;
    private Button uninstallButton;
    private Button openButton;
    private boolean resumeInstall = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("نصب Family Route");
        title.setTextSize(24);
        root.addView(title);

        TextView explanation = new TextView(this);
        explanation.setText("این برنامه فایل FamilyRoute.apk را از گیت‌هاب می‌گیرد و بدون باز کردن فایل‌منیجر نصب می‌کند. اگر نسخهٔ قبلی نصب است، اول با دکمهٔ حذف پاکش کن.");
        explanation.setTextSize(15);
        explanation.setPadding(0, dp(8), 0, dp(16));
        root.addView(explanation);

        statusText = new TextView(this);
        statusText.setText("آماده است.");
        statusText.setTextSize(16);
        statusText.setPadding(0, 0, 0, dp(16));
        root.addView(statusText);

        installButton = new Button(this);
        installButton.setText("دریافت و نصب Family Route");
        installButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                beginInstall();
            }
        });
        root.addView(installButton);

        uninstallButton = new Button(this);
        uninstallButton.setText("حذف Family Route نصب‌شده");
        uninstallButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                uninstallExisting();
            }
        });
        root.addView(uninstallButton);

        openButton = new Button(this);
        openButton.setText("باز کردن Family Route");
        openButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openMain();
            }
        });
        root.addView(openButton);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);

        updateOpenButton();
        handleResult(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleResult(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateOpenButton();
        if (resumeInstall && canInstallPackages()) {
            resumeInstall = false;
            downloadAndInstall();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private boolean isInstalled(String packageName) {
        try {
            getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private boolean canInstallPackages() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    private void updateOpenButton() {
        openButton.setEnabled(isInstalled(MAIN_PACKAGE));
    }

    private void handleResult(Intent intent) {
        if (intent == null || !intent.hasExtra("install_status")) return;
        int status = intent.getIntExtra("install_status", PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra("install_message");
        installButton.setEnabled(true);
        if (status == PackageInstaller.STATUS_SUCCESS) {
            statusText.setText("نصب انجام شد. حالا دکمهٔ «باز کردن Family Route» را بزن.");
        } else {
            statusText.setText("نصب انجام نشد" + (message == null || message.isEmpty() ? "" : ": " + message));
        }
        updateOpenButton();
        intent.removeExtra("install_status");
    }

    private void beginInstall() {
        if (!canInstallPackages()) {
            resumeInstall = true;
            statusText.setText("اجازهٔ «نصب برنامه‌های ناشناس» را برای این برنامه روشن کن و برگرد.");
            Intent settings = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())
            );
            startActivity(settings);
            return;
        }
        downloadAndInstall();
    }

    private void downloadAndInstall() {
        installButton.setEnabled(false);
        statusText.setText("در حال دانلود FamilyRoute.apk…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                File target = new File(getCacheDir(), "FamilyRoute.apk");
                try {
                    download(APK_URL, target);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusText.setText("دانلود شد؛ در حال نصب…");
                            installApk(target);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            installButton.setEnabled(true);
                            statusText.setText("خطا در دانلود: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
                        }
                    });
                }
            }
        }, "family-route-download").start();
    }

    private void download(String urlText, File target) throws Exception {
        URL url = new URL(urlText);
        HttpURLConnection connection = null;
        for (int attempt = 0; attempt < 6; attempt++) {
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "FamilyRouteInstaller/1.0");
            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.isEmpty()) throw new Exception("ریدایرکت نامعتبر");
                url = new URL(url, location);
                continue;
            }
            if (code != 200) {
                connection.disconnect();
                throw new Exception("سرور کد " + code + " داد");
            }
            break;
        }
        if (connection == null) throw new Exception("اتصال برقرار نشد");
        try (InputStream in = connection.getInputStream();
             FileOutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            int read;
            long total = 0;
            long lastReport = 0;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                total += read;
                if (total - lastReport >= 1024 * 1024) {
                    lastReport = total;
                    final long shown = total;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statusText.setText("دانلود: " + (shown / (1024 * 1024)) + " مگابایت");
                        }
                    });
                }
            }
        } finally {
            connection.disconnect();
        }
        if (target.length() < 1024 * 1024) throw new Exception("فایل دانلودشده کامل نیست");
    }

    private void installApk(File apk) {
        try {
            PackageInstaller installer = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL
            );
            params.setSize(apk.length());
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int sessionId = installer.createSession(params);
            PackageInstaller.Session session = installer.openSession(sessionId);
            try {
                OutputStream out = session.openWrite("base.apk", 0, apk.length());
                try {
                    try (InputStream in = new FileInputStream(apk)) {
                        byte[] buffer = new byte[65536];
                        int read;
                        while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                        out.flush();
                    }
                    session.fsync(out);
                } finally {
                    out.close();
                }
                Intent callback = new Intent(this, InstallResultReceiver.class);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                PendingIntent pending = PendingIntent.getBroadcast(this, sessionId, callback, flags);
                session.commit(pending.getIntentSender());
            } finally {
                session.close();
            }
        } catch (Exception e) {
            installButton.setEnabled(true);
            statusText.setText("خطا در نصب: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    private void uninstallExisting() {
        String pkg = null;
        if (isInstalled(MAIN_PACKAGE)) pkg = MAIN_PACKAGE;
        else if (isInstalled(OLD_PACKAGE)) pkg = OLD_PACKAGE;
        if (pkg == null) {
            statusText.setText("نسخه‌ای از Family Route نصب نیست.");
            return;
        }
        startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg)));
    }

    private void openMain() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(MAIN_PACKAGE);
        if (launch == null) {
            statusText.setText("Family Route هنوز نصب نشده است.");
            return;
        }
        startActivity(launch);
    }
}
