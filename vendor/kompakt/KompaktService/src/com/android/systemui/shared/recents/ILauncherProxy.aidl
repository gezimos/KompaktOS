/*
 * Kompakt: the calls of SystemUI's launcher proxy that Kompakt Switcher answers. Same name and
 * codes as frameworks/base/packages/SystemUI/shared/.../ILauncherProxy.aidl; any other call
 * SystemUI makes is oneway and is dropped.
 */
package com.android.systemui.shared.recents;

import android.os.IRemoteCallback;

oneway interface ILauncherProxy {
    void onOverviewToggle() = 6;
    void onOverviewShown(boolean triggeredFromAltTab) = 7;
    void onOverviewHidden(boolean triggeredFromAltTab, boolean triggeredFromHomeKey) = 8;
    void onUnbind(IRemoteCallback reply) = 35;
}
