package com.liskovsoft.smartyoutubetv2.common.app.models.data;

public class SettingsItem {
    public final String title;
    public final String subtitle;
    public final Runnable onClick;
    public int imageResId;

    public SettingsItem(String title, Runnable onClick) {
        this(title, null, onClick, -1);
    }

    public SettingsItem(String title, Runnable onClick, int imageResId) {
        this(title, null, onClick, imageResId);
    }

    public SettingsItem(String title, String subtitle, Runnable onClick, int imageResId) {
        this.title = title;
        this.subtitle = subtitle;
        this.onClick = onClick;
        this.imageResId = imageResId;
    }
}
