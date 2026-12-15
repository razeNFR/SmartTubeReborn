package com.liskovsoft.smartyoutubetv2.tv.presenter;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.drawable.DrawableCompat;
import androidx.leanback.widget.HeaderItem;
import androidx.leanback.widget.Presenter;
import androidx.leanback.widget.Row;
import androidx.leanback.widget.RowHeaderPresenter;

import com.liskovsoft.smartyoutubetv2.tv.R;

import java.util.Locale;

/**
 * Google TV: row titles in white with an icon that matches the row topic
 */
public class GtvRowHeaderPresenter extends RowHeaderPresenter {
    // Keywords (lower case, fr and en) -> icon. The first match wins.
    private static final Object[][] ICONS = {
            {new String[] {"continuer", "continue", "historique", "history", "regardé", "watched"}, R.drawable.icon_history},
            {new String[] {"short"}, R.drawable.icon_shorts},
            {new String[] {"direct", "live"}, R.drawable.icon_live},
            {new String[] {"musique", "music", "clip"}, R.drawable.icon_music},
            {new String[] {"jeu", "gaming", "game"}, R.drawable.icon_gaming},
            {new String[] {"actualit", "news", "info"}, R.drawable.icon_news},
            {new String[] {"sport"}, R.drawable.icon_sports},
            {new String[] {"tendance", "trending", "populaire", "popular"}, R.drawable.icon_trending},
            {new String[] {"récemment", "recent", "nouveau", "new", "publié"}, R.drawable.icon_notification},
            {new String[] {"abonn", "subscri"}, R.drawable.icon_subscriptions},
            {new String[] {"playlist", "mix"}, R.drawable.icon_playlist},
            {new String[] {"enfant", "kids"}, R.drawable.icon_kids_home},
            {new String[] {"recommand", "recommended", "pour vous", "for you"}, R.drawable.icon_home},
    };
    private static final int DEFAULT_ICON = R.drawable.icon_trending;

    @Override
    public void onBindViewHolder(Presenter.ViewHolder viewHolder, Object item) {
        super.onBindViewHolder(viewHolder, item);

        TextView title = viewHolder.view.findViewById(R.id.row_header);

        if (title == null) {
            return;
        }

        Context context = title.getContext();
        HeaderItem header = item instanceof Row ? ((Row) item).getHeaderItem() : null;
        String name = header != null ? header.getName() : null;

        title.setTextColor(ContextCompat.getColor(context, R.color.gtv_text_primary));
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, context.getResources().getDimension(R.dimen.gtv_row_title_text_size));
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(true);

        if (name == null || name.isEmpty()) {
            title.setCompoundDrawablesRelative(null, null, null, null);
            return;
        }

        Drawable icon = ContextCompat.getDrawable(context, getIcon(name));

        if (icon != null) {
            int size = context.getResources().getDimensionPixelSize(R.dimen.gtv_row_title_icon_size);
            icon = DrawableCompat.wrap(icon.mutate());
            DrawableCompat.setTint(icon, com.liskovsoft.smartyoutubetv2.tv.util.ModernCardStyle.getAccentColor(context));
            icon.setBounds(0, 0, size, size);
        }

        title.setCompoundDrawablesRelative(icon, null, null, null);
        title.setCompoundDrawablePadding(context.getResources().getDimensionPixelSize(R.dimen.gtv_row_title_icon_padding));
    }

    /**
     * Always fully visible (the default dims the titles of the unselected rows)
     */
    @Override
    protected void onSelectLevelChanged(RowHeaderPresenter.ViewHolder holder) {
        holder.view.setAlpha(1f);
    }

    private static int getIcon(String name) {
        String lowerName = name.toLowerCase(Locale.ROOT);

        for (Object[] entry : ICONS) {
            for (String keyword : (String[]) entry[0]) {
                if (lowerName.contains(keyword)) {
                    return (int) entry[1];
                }
            }
        }

        return DEFAULT_ICON;
    }
}
