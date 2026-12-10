package io.linkup.app.agent;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import org.json.JSONObject;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;

/** A one-shot request to open an exact Android launcher component after an explicit user decision. */
final class AgentAppLaunch {
    private final String id=UUID.randomUUID().toString();
    private final Intent target;
    private final String label;
    private final long deadline=SystemClock.elapsedRealtime()+25_000;
    private final CompletableFuture<String> answer=new CompletableFuture<>();

    private AgentAppLaunch(Intent target,String label) {
        this.target=target;
        this.label=label;
    }

    static AgentAppLaunch prepare(Context context,String packageName) {
        if (!packageName.matches("[A-Za-z0-9._]{1,255}") || context.getPackageName().equals(packageName)) {
            throw new IllegalArgumentException("App launch unavailable");
        }
        var manager=context.getPackageManager();
        Intent launch=manager.getLaunchIntentForPackage(packageName);
        var component=launch==null ? null : launch.getComponent();
        if (component==null || !packageName.equals(component.getPackageName())) {
            throw new IllegalArgumentException("App launch unavailable");
        }
        try {
            String label=manager.getActivityInfo(component,0).loadLabel(manager).toString()
                    .replaceAll("[\\p{Cc}\\p{Cf}]"," ").trim();
            Intent target=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component);
            return new AgentAppLaunch(target,label.isEmpty() ? packageName : label.substring(0,Math.min(label.length(),96)));
        } catch (android.content.pm.PackageManager.NameNotFoundException gone) {
            throw new IllegalArgumentException("App launch unavailable",gone);
        }
    }

    String id() { return id; }
    String packageName() { return target.getComponent().getPackageName(); }

    boolean matches(String value) {
        return id.equals(value) && !answer.isDone() && SystemClock.elapsedRealtime()<deadline;
    }

    JSONObject view() throws Exception {
        return new JSONObject().put("id",id).put("label",label).put("package",packageName());
    }

    synchronized boolean approve(Activity host,String value,BooleanSupplier current) {
        if (!matches(value) || !current.getAsBoolean() || host.isFinishing() || !host.hasWindowFocus()) return false;
        try {
            host.startActivity(new Intent(target));
            return answer.complete("launch_requested");
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            answer.complete("unavailable");
            return false;
        }
    }

    synchronized void decline() { answer.complete("declined"); }

    String result() throws InterruptedException {
        try {
            return answer.get(Math.max(1,deadline-SystemClock.elapsedRealtime()),TimeUnit.MILLISECONDS);
        } catch (TimeoutException expired) {
            synchronized (this) {
                answer.complete("expired");
                return answer.getNow("expired");
            }
        } catch (ExecutionException impossible) {
            throw new IllegalStateException("App launch decision failed",impossible);
        }
    }
}
