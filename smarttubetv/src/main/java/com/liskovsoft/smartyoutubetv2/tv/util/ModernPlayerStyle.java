package com.liskovsoft.smartyoutubetv2.tv.util;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Presenter;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.RequestOptions;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.presenters.PlaybackPresenter;
import com.liskovsoft.smartyoutubetv2.tv.R;
import com.liskovsoft.smartyoutubetv2.tv.ui.mod.leanback.playerglue.framedrops.PlaybackBaseControlGlue;
import com.liskovsoft.smartyoutubetv2.tv.ui.playback.other.VideoPlayerGlue;

import java.util.Locale;

/**
 * Google TV player: description above the progress bar (channel, title, info pills)
 */
public final class ModernPlayerStyle {
    private static final String INFO_SEPARATOR = "[•·]";

    private ModernPlayerStyle() {}

    public static void stylePill(TextView view) {
        Context context = view.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable pill = new GradientDrawable();
        pill.setCornerRadius(6 * density);
        pill.setColor(0x28FFFFFF);
        view.setBackground(pill);
        view.setTextColor(0xEBFFFFFF);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setShadowLayer(0, 0, 0, 0);
        view.setPadding((int) (8 * density), (int) (2.5f * density), (int) (8 * density), (int) (2.5f * density));
        view.setMaxLines(1);
    }

    public static class DescriptionPresenter extends Presenter {
        static final class Holder extends ViewHolder {
            final ImageView avatar;
            final TextView title;
            final TextView metaLine;
            final LinearLayout pills;
            final TextView live;
            String avatarUrl;

            Holder(View view, ImageView avatar, TextView title, TextView metaLine,
                   LinearLayout pills, TextView live) {
                super(view);
                this.avatar = avatar;
                this.title = title;
                this.metaLine = metaLine;
                this.pills = pills;
                this.live = live;
            }
        }

        @Override
        public ViewHolder onCreateViewHolder(ViewGroup parent) {
            Context context = parent.getContext();
            float density = context.getResources().getDisplayMetrics().density;

            LinearLayout root = new LinearLayout(context);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Line 1: Crisp cinema title
            TextView title = createText(context, 23, R.color.gtv_text_primary, true);
            title.setMaxLines(2);
            title.setLineSpacing(0, 1.06f);
            LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            root.addView(title, titleParams);

            // Line 2: Single clean unified metadata row (avatar + "Channel · Views · Date" + subtle frosted quality/speed/live chips)
            LinearLayout metaRow = new LinearLayout(context);
            metaRow.setOrientation(LinearLayout.HORIZONTAL);
            metaRow.setGravity(Gravity.CENTER_VERTICAL);
            metaRow.setMinimumHeight((int) (26 * density));
            LinearLayout.LayoutParams metaRowParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            metaRowParams.topMargin = (int) (6 * density);
            root.addView(metaRow, metaRowParams);

            ImageView avatar = new ImageView(context);
            avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
            avatar.setVisibility(View.GONE);
            int avatarSize = (int) (22 * density);
            LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(avatarSize, avatarSize);
            avatarParams.setMarginEnd((int) (8 * density));
            metaRow.addView(avatar, avatarParams);

            TextView metaLine = createText(context, 14, R.color.gtv_text_secondary, false);
            metaLine.setTextColor(0xCCFFFFFF);
            LinearLayout.LayoutParams metaLineParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            metaRow.addView(metaLine, metaLineParams);

            // Compact borderless status/quality/speed chips sitting inline on the same baseline
            LinearLayout pills = new LinearLayout(context);
            pills.setId(R.id.gtv_player_pills);
            pills.setOrientation(LinearLayout.HORIZONTAL);
            pills.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams pillsParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pillsParams.setMarginStart((int) (10 * density));
            metaRow.addView(pills, pillsParams);

            TextView live = createPill(context, pills);
            live.setText("● " + context.getString(R.string.badge_live).toUpperCase(Locale.ROOT));
            live.setTextColor(Color.WHITE);
            ((GradientDrawable) live.getBackground()).setColor(0xFFE53935);

            return new Holder(root, avatar, title, metaLine, pills, live);
        }

        @Override
        public void onBindViewHolder(ViewHolder viewHolder, Object item) {
            Holder holder = (Holder) viewHolder;
            Context context = holder.view.getContext();
            PlaybackBaseControlGlue glue = item instanceof PlaybackBaseControlGlue ? (PlaybackBaseControlGlue) item : null;
            Video video = PlaybackPresenter.instance(context).getVideo();

            CharSequence newTitle = glue != null ? glue.getTitle() : (video != null ? video.getTitle() : null);
            if (!TextUtils.equals(holder.title.getText(), newTitle)) {
                holder.title.setText(newTitle);
            }

            String avatarUrl = glue instanceof VideoPlayerGlue ? ((VideoPlayerGlue) glue).getChannelIconUrl() : null;
            int avatarVis = !TextUtils.isEmpty(avatarUrl) ? View.VISIBLE : View.GONE;
            if (holder.avatar.getVisibility() != avatarVis) {
                holder.avatar.setVisibility(avatarVis);
            }
            if (!TextUtils.isEmpty(avatarUrl) && !avatarUrl.equals(holder.avatarUrl)) {
                holder.avatarUrl = avatarUrl;
                Glide.with(context).load(avatarUrl).apply(RequestOptions.circleCropTransform()).into(holder.avatar);
            }

            bindInfo(holder, video);
        }

        private static void bindInfo(Holder holder, Video video) {
            Context context = holder.view.getContext();
            String author = video != null ? video.getAuthor() : null;
            String views = null;
            String date = null;
            CharSequence info = video != null ? video.getSecondTitleFull() : null;

            if (info != null) {
                for (String part : info.toString().split(INFO_SEPARATOR)) {
                    String trimmed = part.trim();
                    if (views == null && ModernCardStyle.isViewsCount(trimmed)) {
                        views = ModernCardStyle.shortenViews(trimmed);
                    } else if (date == null && ModernCardStyle.isDate(trimmed)) {
                        date = trimmed;
                    }
                }
            }

            SpannableStringBuilder line = new SpannableStringBuilder();
            if (!TextUtils.isEmpty(author)) {
                int start = line.length();
                line.append(author);
                line.setSpan(new ForegroundColorSpan(0xF5FFFFFF), start, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                line.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), start, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (!TextUtils.isEmpty(views)) {
                if (line.length() > 0) {
                    line.append("  ·  ");
                }
                line.append(views);
                int percent = video != null ? getLikePercent(video.likeCount, video.dislikeCount) : -1;
                if (percent >= 0) {
                    line.append(" (");
                    int start = line.length();
                    line.append(String.format(Locale.getDefault(), "%d%%", percent));
                    line.setSpan(new ForegroundColorSpan(ContextCompat.getColor(context, ModernCardStyle.getLikeColorRes(percent))),
                            start, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    line.append(")");
                }
            }
            if (!TextUtils.isEmpty(date)) {
                if (line.length() > 0) {
                    line.append("  ·  ");
                }
                line.append(date);
            }

            setText(holder.metaLine, line);
            int liveVis = video != null && video.isLive ? View.VISIBLE : View.GONE;
            if (holder.live.getVisibility() != liveVis) {
                holder.live.setVisibility(liveVis);
            }
        }

        @Override
        public void onUnbindViewHolder(ViewHolder viewHolder) {
            // NOP
        }

        private static TextView createText(Context context, int sizeSp, int colorRes, boolean medium) {
            TextView text = new TextView(context);
            text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
            text.setTextColor(ContextCompat.getColor(context, colorRes));
            text.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
            text.setShadowLayer(10, 0, 2, 0xCC000000);
            text.setMaxLines(1);
            text.setEllipsize(TextUtils.TruncateAt.END);
            return text;
        }

        private static TextView createPill(Context context, LinearLayout parent) {
            TextView pill = new TextView(context);
            stylePill(pill);
            pill.setVisibility(View.GONE);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd((int) (6 * context.getResources().getDisplayMetrics().density));
            parent.addView(pill, params);
            return pill;
        }

        private static void setText(TextView view, CharSequence text) {
            if (!TextUtils.equals(view.getText(), text)) {
                view.setText(text);
            }
            int vis = TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE;
            if (view.getVisibility() != vis) {
                view.setVisibility(vis);
            }
        }
    }

    /**
     * Pretty counts ("57,8K", "636", "1,2 M") to a share of likes, -1 if unknown
     */
    static int getLikePercent(String likes, String dislikes) {
        double like = parseCount(likes);
        double dislike = parseCount(dislikes);
        if (like < 0) {
            return -1;
        }
        double votes = like + Math.max(dislike, 0);
        return votes > 0 ? (int) Math.round(like * 100 / votes) : -1;
    }

    private static double parseCount(String count) {
        if (count == null) {
            return -1;
        }
        String value = count.replace('\u00A0', ' ').replace('\u202F', ' ').trim().toLowerCase(Locale.ROOT);
        double multiplier = 1;
        if (value.endsWith("mrd") || value.endsWith("md") || value.endsWith("b")) {
            multiplier = 1e9;
        } else if (value.endsWith("mio") || value.endsWith("mln") || value.endsWith("m")) {
            multiplier = 1e6;
        } else if (value.endsWith("tsd") || value.endsWith("mil") || value.endsWith("k")) {
            multiplier = 1e3;
        }
        if (multiplier == 1) {
            // Exact vote counts without a suffix only contain thousands separators ("1,234", "1.234", "1 234")
            String digits = value.replaceAll("[^0-9]", "");
            try {
                return digits.isEmpty() ? -1 : Double.parseDouble(digits);
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        String number = value.replaceAll("[^0-9,.]", "").replace(',', '.');
        int lastDot = number.lastIndexOf('.');
        if (lastDot > 0 && number.indexOf('.') != lastDot) {
            number = number.substring(0, lastDot).replace(".", "") + number.substring(lastDot);
        }
        try {
            return number.isEmpty() ? -1 : Double.parseDouble(number) * multiplier;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
