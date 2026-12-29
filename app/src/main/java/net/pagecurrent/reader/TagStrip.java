package net.pagecurrent.reader;

import android.content.Context;
import android.view.Gravity;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** Reusable row of independent tag targets. A horizontal swipe reveals long tag lists. */
@android.annotation.SuppressLint("ViewConstructor") // Built with a click handler, never inflated from XML.
final class TagStrip extends HorizontalScrollView {
    private final LinearLayout row;
    private final Consumer<String> action;
    private final boolean dark;
    private List<String> tags = Collections.emptyList();

    TagStrip(Context context, Consumer<String> action) {
        this(context, action, false);
    }

    TagStrip(Context context, Consumer<String> action, boolean dark) {
        super(context);
        this.action = action;
        this.dark = dark;
        setHorizontalScrollBarEnabled(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        addView(row);
        setVisibility(GONE);
    }

    void bind(List<String> values) {
        if (tags.equals(values)) return;
        tags = values;
        row.removeAllViews();
        scrollTo(0, 0);
        for (String tag : tags) {
            if (tag.trim().isEmpty()) continue;
            TextView chip = new TextView(getContext());
            chip.setText(tag);
            chip.setTextSize(12);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setMinWidth(dp(48));
            chip.setPadding(dp(11), 0, dp(11), 0);
            chip.setContentDescription("搜索标签 " + tag);
            chip.setFocusable(true);
            chip.setOnClickListener(view -> action.accept(tag));
            style(chip, false);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(44));
            params.setMarginEnd(dp(6));
            row.addView(chip, params);
        }
        setVisibility(row.getChildCount() == 0 ? GONE : VISIBLE);
    }

    void markChoices(List<String> selected) {
        for (int i = 0; i < row.getChildCount(); i++) {
            TextView chip = (TextView) row.getChildAt(i);
            String tag = chip.getText().toString();
            boolean active = SearchFilters.contains(selected, tag);
            if (chip.isSelected() != active) style(chip, active);
            chip.setContentDescription((active ? "取消选择标签 " : "选择标签 ") + tag);
        }
    }

    private void style(TextView chip, boolean active) {
        chip.setSelected(active);
        ReaderUi.Palette palette = ReaderUi.palette(getContext());
        int fill = active ? (dark ? ReaderUi.NIGHT_ACCENT : palette.accent())
                : (dark ? ReaderUi.NIGHT_TONAL : palette.tonal());
        int ink = active ? (dark ? ReaderUi.NIGHT : palette.onAccent())
                : (dark ? ReaderUi.NIGHT_ACCENT : palette.accent());
        chip.setTextColor(ink);
        chip.setBackground(ReaderUi.ripple(getContext(), fill, ReaderUi.RADIUS, 0));
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
