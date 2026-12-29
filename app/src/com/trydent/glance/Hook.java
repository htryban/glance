package com.trydent.glance;

import android.content.Context;
import android.os.Looper;
import android.util.AttributeSet;
import android.util.Log;
import android.view.SurfaceControl;
import android.widget.TextView;

import java.lang.reflect.Constructor;
import java.util.Arrays;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * Launcher: Android refuses to load an app's own fonts inside a widget, so the font is put on here, only on views that
 * carry this widget's tags ("glance:weight:optical size").
 */
public class Hook extends XposedModule {
    private static final String TAG = "Glance";

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        try {
            Constructor<?> made = TextView.class.getDeclaredConstructor(Context.class, AttributeSet.class, int.class, int.class);
            hook(made).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object r = chain.proceed();
                TextView v = (TextView) chain.getThisObject();
                if (v.getTag() instanceof String && ((String) v.getTag()).startsWith("glance")) Fonts.dress(v);
                return r;
            });
            log(Log.INFO, TAG, "font hook installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "install failed, widget keeps the built-in font", t);
        }
        try {
            hook(SurfaceControl.Transaction.class.getDeclaredMethod("setBlurRegions", SurfaceControl.class, float[][].class))
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(chain -> {
                        Object[] args = chain.getArgs().toArray();
                        args[1] = both(String.valueOf(args[0]), (float[][]) args[1], Looper.myLooper() == Looper.getMainLooper());
                        return chain.proceed(args);
                    });
            log(Log.INFO, TAG, "blur hook installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "no blur next to the launcher's own", t);
        }
    }

    private String window = "";
    private float[][] folders = {}, glass = {};

    /**
     * A window has one list of blurred places. Moto's launcher sends its own (the folders) with every frame, from the main
     * thread; Android sends that of the views (Glass.java), from the render thread, when it changes. Each would wipe out
     * the other, so whichever is sent takes the latest of the other one along.
     */
    private synchronized float[][] both(String surface, float[][] sent, boolean main) {
        String name = surface.split("/@")[0];
        if (!name.contains("com.motorola.launcher3/")) return sent;
        if (!name.equals(window)) {
            window = name;
            folders = glass = new float[0][];
        }
        if (sent == null) sent = new float[0][];
        if (main) folders = sent; else glass = sent;
        float[][] all = Arrays.copyOf(folders, folders.length + glass.length);
        System.arraycopy(glass, 0, all, folders.length, glass.length);
        return all;
    }
}
