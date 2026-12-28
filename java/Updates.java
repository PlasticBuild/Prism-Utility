package com.plasticbuild.prism;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.*;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Checks on foreground entry. User approval is required both here and in Android. */
public final class Updates {
  private final Activity activity;
  private final SharedPreferences prefs;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private boolean resumed, closed, checking, manual, downloading;
  private Runnable pending;
  private UpdateRelease needsPermission;
  private AlertDialog dialog;
  private ProgressDialog progress;
  private final java.util.concurrent.atomic.AtomicBoolean cancelled = new java.util.concurrent.atomic.AtomicBoolean();

  public Updates(Activity activity) {
    this.activity = activity;
    prefs = activity.getSharedPreferences("updates", Context.MODE_PRIVATE);
  }

  public boolean automatic() {
    return prefs.getBoolean("auto", true);
  }

  public void setAutomatic(boolean enabled) {
    prefs.edit().putBoolean("auto", enabled).apply();
    if (enabled) schedule();
  }

  public void onResume() {
    resumed = true;
    if (needsPermission != null) {
      UpdateRelease release = needsPermission;
      needsPermission = null;
      if (activity.getPackageManager().canRequestPackageInstalls()) download(release);
      else toast("Installation permission was not granted. No update was downloaded.");
    } else if (pending != null) {
      Runnable result = pending;
      pending = null;
      result.run();
    } else schedule();
  }

  public void onPause() {
    resumed = false;
  }

  public void close() {
    closed = true;
    pending = null;
    cancelled.set(true);
    worker.shutdownNow();
    if (progress != null) progress.dismiss();
    if (dialog != null) dialog.dismiss();
  }

  private void schedule() {
    long elapsed = System.currentTimeMillis() - prefs.getLong("checked", 0L);
    if (automatic() && (elapsed < 0 || elapsed >= 86400000L)) check(false);
  }

  private void deliver(Runnable result) {
    activity.runOnUiThread(
        () -> {
          if (closed || activity.isFinishing() || activity.isDestroyed()) return;
          if (resumed) result.run();
          else pending = result;
        });
  }

  private void toast(String text) {
    Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
  }

  public void check() {
    check(true);
  }

  private void check(boolean requested) {
    if (closed) return;
    if (downloading || needsPermission != null) {
      if (requested) toast("Downloading and verifying Prism Utility…");
      return;
    }
    if (requested) {
      manual = true;
      toast("Checking GitHub…");
    }
    if (checking) return;
    checking = true;
    prefs.edit().putLong("checked", System.currentTimeMillis()).apply();
    worker.execute(
        () -> {
          try {
            PackageInfo installed =
                activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            UpdateRelease release = UpdateRelease.latest(installed.versionName);
            deliver(() -> finishCheck(release, false));
          } catch (Exception e) {
            deliver(() -> finishCheck(null, true));
          }
        });
  }

  private void finishCheck(UpdateRelease release, boolean failed) {
    checking = false;
    boolean requested = manual;
    manual = false;
    if (release == null) {
      if (requested)
        toast(failed ? "Couldn’t check GitHub. Please try again later." : "Prism Utility is up to date.");
      return;
    }
    if (!requested && (ExportService.running || !automatic() || release.version.equals(prefs.getString("shown", ""))))
      return;
    prefs.edit().putString("shown", release.version).apply();
    dialog =
        new AlertDialog.Builder(activity)
            .setTitle("Prism Utility " + release.version + " is available")
            .setMessage(
                "Save any work first. Download size: " + String.format(java.util.Locale.US, "%.0f MiB", release.size / 1048576.0) + ". Prism will download the APK from GitHub and verify its"
                    + " signature. Android will ask you to confirm installation.")
            .setNegativeButton("Later", null)
            .setPositiveButton("Update", (d, i) -> begin(release))
            .show();
  }

  private void begin(UpdateRelease release) {
    if (ExportService.running) { toast("Finish your export before updating."); return; }
    if (activity.getPackageManager().canRequestPackageInstalls()) {
      download(release);
      return;
    }
    dialog =
        new AlertDialog.Builder(activity)
            .setTitle("Allow updates from Prism Utility")
            .setMessage("In Android settings, allow this source and return to Prism Utility to continue.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton(
                "Open settings",
                (d, i) -> {
                  try {
                    needsPermission = release;
                    activity.startActivity(
                        new Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName())));
                  } catch (RuntimeException blocked) {
                    needsPermission = null;
                    toast(
                        "Android blocked the permission screen. Check Install unknown apps in"
                            + " Settings.");
                  }
                })
            .show();
  }

  private void download(UpdateRelease release) {
    if (ExportService.running || downloading) { toast("Finish your export before updating."); return; }
    if (activity.getCacheDir().getUsableSpace() < release.size * 2) { toast("Free more storage before updating."); return; }
    downloading = true;
    cancelled.set(false);
    progress = new ProgressDialog(activity);
    progress.setTitle("Downloading Prism Utility " + release.version);
    progress.setMessage("Verifying the downloaded APK before installation.");
    progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
    progress.setMax(100);
    progress.setCancelable(false);
    progress.setButton(android.content.DialogInterface.BUTTON_NEGATIVE, "Cancel", (d,i) -> cancelled.set(true));
    progress.show();
    worker.execute(
        () -> {
          File temp = null;
          try {
            temp = File.createTempFile("candidate-", ".apk", activity.getCacheDir());
            final int[] last = {-1};
            release.download(temp, bytes -> {
              int percent = (int)(bytes * 100 / release.size);
              if (percent != last[0]) {
                last[0] = percent;
                activity.runOnUiThread(() -> { if (!closed && progress != null) progress.setProgress(percent); });
              }
            }, cancelled::get);
            verify(temp, release.version);
            if (cancelled.get() || Thread.currentThread().isInterrupted()
                || !temp.renameTo(UpdateProvider.target(activity)))
              throw new IOException("Could not stage update");
            deliver(this::install);
          } catch (Exception e) {
            deliver(
                () -> {
                  downloading = false;
                  if (progress != null) { progress.dismiss(); progress = null; }
                  toast(cancelled.get() ? "Update cancelled." : "Couldn’t download or verify the update. Nothing was installed.");
                });
          } finally {
            if (temp != null) temp.delete();
          }
        });
  }

  private void verify(File apk, String expectedVersion) throws Exception {
    PackageManager pm = activity.getPackageManager();
    PackageInfo current =
        pm.getPackageInfo(activity.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
    PackageInfo next =
        pm.getPackageArchiveInfo(apk.getAbsolutePath(), PackageManager.GET_SIGNING_CERTIFICATES);
    verifyCandidate(current, next, expectedVersion);
  }

  static void verifyCandidate(PackageInfo current, PackageInfo next, String expectedVersion) {
    if (next == null
        || !current.packageName.equals(next.packageName)
        || next.getLongVersionCode() <= current.getLongVersionCode()
        || !expectedVersion.equals(next.versionName)
        || current.signingInfo == null
        || next.signingInfo == null) throw new SecurityException("Unexpected package or version");
    Signature[] oldSigners = current.signingInfo.getApkContentsSigners();
    Signature[] newSigners = next.signingInfo.getApkContentsSigners();
    if (oldSigners.length == 0
        || oldSigners.length != newSigners.length
        || !new HashSet<>(Arrays.asList(oldSigners))
            .equals(new HashSet<>(Arrays.asList(newSigners))))
      throw new SecurityException("Unexpected signing certificate");
  }

  private void install() {
    downloading = false;
    if (progress != null) { progress.dismiss(); progress = null; }
    if (cancelled.get() || ExportService.running) {
      UpdateProvider.target(activity).delete(); toast("Update paused. Check for updates again when ready."); return;
    }
    // Grant only a read-only URI to the installer. The system owns confirmation.
    try {
      activity.startActivity(
          new Intent(Intent.ACTION_INSTALL_PACKAGE, UpdateProvider.URI)
              .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    } catch (ActivityNotFoundException | SecurityException unavailable) {
      try {
        activity.startActivity(
            new Intent(Intent.ACTION_VIEW)
                .setDataAndType(UpdateProvider.URI, UpdateProvider.MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
      } catch (RuntimeException blocked) {
        toast("Android could not open the package installer.");
      }
    }
  }
}
