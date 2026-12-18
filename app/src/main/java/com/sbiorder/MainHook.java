package com.sbiorder;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class MainHook implements IXposedHookLoadPackage {

    private static final String TAG = "SBIconOrder";
    private static final String PKG_SYSTEMUI = "com.android.systemui";

    private static final String[] ICON_LIST_CLASSES = {
            "com.android.systemui.statusbar.phone.StatusBarIconList",
            "com.android.systemui.statusbar.phone.ui.StatusBarIconList"
    };

    private static final String[] COLLAPSED_FRAGMENT_CLASSES = {
            "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
            "com.android.systemui.statusbar.phone.CollapsedStatusBarFragment"
    };

    private static final String PHONE_STATUS_BAR_VIEW =
            "com.android.systemui.statusbar.phone.PhoneStatusBarView";

    private static final Set<String[]> SWAPPED =
            Collections.newSetFromMap(new WeakHashMap<String[], Boolean>());

    private static volatile boolean sIconListSwapped = false;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!PKG_SYSTEMUI.equals(lpparam.packageName)) {
            return;
        }
        XposedBridge.log(TAG + ": loaded into SystemUI");

        hookIconList(lpparam);
        hookCollapsedFragment(lpparam);
        hookPhoneStatusBarView(lpparam);
    }

    private void hookIconList(XC_LoadPackage.LoadPackageParam lp) {
        for (String cls : ICON_LIST_CLASSES) {
            try {
                Class<?> c = XposedHelpers.findClass(cls, lp.classLoader);
                XposedBridge.hookAllConstructors(c, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args == null || param.args.length != 1) {
                            return;
                        }
                        if (!(param.args[0] instanceof String[])) {
                            return;
                        }
                        swapSlots((String[]) param.args[0]);
                    }
                });
                XposedBridge.log(TAG + ": hooked " + cls);
                return;
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": skip " + cls + " -> " + t);
            }
        }
    }

    private static void swapSlots(String[] slots) {
        if (slots == null || slots.length < 2) {
            return;
        }
        synchronized (SWAPPED) {
            if (SWAPPED.contains(slots)) {
                return;
            }
        }

        int wifi = -1;
        int mobile = -1;
        for (int i = 0; i < slots.length; i++) {
            String s = slots[i];
            if (s == null) {
                continue;
            }
            if (wifi < 0 && "wifi".equals(s)) {
                wifi = i;
            } else if (mobile < 0 && "mobile".equals(s)) {
                mobile = i;
            }
        }

        if (wifi < 0 || mobile < 0 || wifi == mobile) {
            XposedBridge.log(TAG + ": slots not found, wifi=" + wifi + " mobile=" + mobile);
            return;
        }

        String tmp = slots[wifi];
        slots[wifi] = slots[mobile];
        slots[mobile] = tmp;

        synchronized (SWAPPED) {
            SWAPPED.add(slots);
        }
        sIconListSwapped = true;
        XposedBridge.log(TAG + ": swapped slots wifi=" + wifi + " mobile=" + mobile);
    }

    private void hookCollapsedFragment(XC_LoadPackage.LoadPackageParam lp) {
        for (String cls : COLLAPSED_FRAGMENT_CLASSES) {
            try {
                XposedHelpers.findAndHookMethod(cls, lp.classLoader, "onViewCreated",
                        View.class, Bundle.class, new XC_MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                try {
                                    reorder((View) param.args[0]);
                                } catch (Throwable t) {
                                    XposedBridge.log(TAG + ": reorder(fragment) err " + t);
                                }
                            }
                        });
                XposedBridge.log(TAG + ": hooked " + cls + ".onViewCreated");
                return;
            } catch (Throwable t) {
                XposedBridge.log(TAG + ": skip " + cls + " -> " + t);
            }
        }
    }

    private void hookPhoneStatusBarView(XC_LoadPackage.LoadPackageParam lp) {
        try {
            XposedHelpers.findAndHookMethod(PHONE_STATUS_BAR_VIEW, lp.classLoader,
                    "onAttachedToWindow", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                reorder((View) param.thisObject);
                            } catch (Throwable t) {
                                XposedBridge.log(TAG + ": reorder(statusbarview) err " + t);
                            }
                        }
                    });
            XposedBridge.log(TAG + ": hooked " + PHONE_STATUS_BAR_VIEW + ".onAttachedToWindow");
        } catch (Throwable t) {
            XposedBridge.log(TAG + ": skip PhoneStatusBarView -> " + t);
        }
    }

    private static void reorder(View root) {
        if (root == null || sIconListSwapped) {
            return;
        }

        int wifiId = root.getResources().getIdentifier(
                "status_bar_wifi_group", "id", PKG_SYSTEMUI);
        int mobileId = root.getResources().getIdentifier(
                "status_bar_mobile_group", "id", PKG_SYSTEMUI);

        if (wifiId == 0 || mobileId == 0) {
            wifiId = root.getResources().getIdentifier(
                    "status_bar_wifi", "id", PKG_SYSTEMUI);
            mobileId = root.getResources().getIdentifier(
                    "status_bar_mobile", "id", PKG_SYSTEMUI);
        }

        if (wifiId == 0 || mobileId == 0) {
            return;
        }

        View wifi = root.findViewById(wifiId);
        View mobile = root.findViewById(mobileId);
        if (wifi == null || mobile == null) {
            return;
        }
        if (!(wifi.getParent() instanceof ViewGroup)) {
            return;
        }

        ViewGroup parent = (ViewGroup) wifi.getParent();
        if (parent != mobile.getParent()) {
            return;
        }

        swapChildren(parent, wifi, mobile);
    }

    private static void swapChildren(ViewGroup parent, View a, View b) {
        int ia = parent.indexOfChild(a);
        int ib = parent.indexOfChild(b);
        if (ia < 0 || ib < 0 || ia == ib) {
            return;
        }

        int lo = Math.min(ia, ib);
        int hi = Math.max(ia, ib);

        View lowView = parent.getChildAt(lo);
        View highView = parent.getChildAt(hi);

        parent.removeViewAt(hi);
        parent.removeViewAt(lo);
        parent.addView(highView, lo);
        parent.addView(lowView, hi);

        XposedBridge.log(TAG + ": reordered children " + lo + " <-> " + hi);
    }
}

