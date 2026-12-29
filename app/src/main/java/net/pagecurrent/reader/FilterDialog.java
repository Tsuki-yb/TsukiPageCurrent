package net.pagecurrent.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

final class FilterDialog {
    private final Activity activity;
    private final LinearLayout form;
    private final ReaderUi.Palette palette;

    FilterDialog(Activity activity) {
        this.activity = activity;
        palette = ReaderUi.palette(activity);
        form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(10), dp(18), dp(12));
        form.setFocusableInTouchMode(true);
    }

    void show(SearchFilters filters, List<String> suggestions, boolean discovery, boolean hasKeyword,
              Consumer<SearchFilters> apply) {
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        EditText include = field("包含标签", "多个标签用逗号分隔", TextUtils.join("，", filters.include()));
        if (!suggestions.isEmpty()) {
            TagStrip choices = new TagStrip(activity, tag -> {
                List<String> tags = new ArrayList<>(SearchFilters.parse(include.getText().toString()));
                if (!tags.removeIf(item -> SearchFilters.key(item).equals(SearchFilters.key(tag)))) tags.add(tag);
                include.setText(TextUtils.join("，", tags));
                include.setSelection(include.length());
            });
            choices.bind(suggestions);
            choices.markChoices(filters.include());
            include.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) { choices.markChoices(SearchFilters.parse(s.toString())); }
            });
            form.addView(choices);
        }
        RadioGroup rule = new RadioGroup(activity);
        rule.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton any = option(rule, "任一即可");
        RadioButton all = option(rule, "全部含有");
        rule.check(filters.all() ? all.getId() : any.getId());
        form.addView(rule);
        EditText exclude = field("排除标签", "含其中任一标签即隐藏", TextUtils.join("，", filters.exclude()));
        TextView textHeader = ReaderUi.text(activity, "标题与作者", 15, palette.text(), true);
        textHeader.setPadding(0, dp(18), 0, dp(2));
        form.addView(textHeader);
        EditText title = field("标题包含", "输入标题片段", filters.title());
        EditText author = field("作者包含", "输入作者名", filters.author());
        EditText block = field("标题不含", "排除指定字词", filters.blockedTitle());
        CheckBox read = check("隐藏已读", filters.hideRead());
        CheckBox favorites = check("隐藏收藏", filters.hideFavorites());
        if (discovery) {
            LinearLayout flags = new LinearLayout(activity);
            flags.addView(read, new LinearLayout.LayoutParams(0, -2, 1));
            flags.addView(favorites, new LinearLayout.LayoutParams(0, -2, 1));
            form.addView(flags);
            note(hasKeyword ? "按关键词搜索，再逐页筛选。标签按完整名称匹配。"
                    : "可只选标签搜索。未指定标签、作者或标题时，筛选当前榜单或推荐。");
        }
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(discovery ? "筛选作品" : "筛选书架")
                .setView(scroll).setPositiveButton("应用", null).setNegativeButton("取消", null)
                .setNeutralButton("重置", (d, which) -> apply.accept(SearchFilters.NONE)).create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            List<String> required = SearchFilters.parse(include.getText().toString());
            List<String> blocked = SearchFilters.parse(exclude.getText().toString());
            for (String tag : required) {
                if (SearchFilters.contains(blocked, tag)) {
                    exclude.requestFocus();
                    exclude.setError("已在包含标签中选择「" + tag + "」");
                    return;
                }
            }
            if (discovery && !hasKeyword && any.isChecked() && required.size() > 8) {
                include.requestFocus();
                include.setError("每个标签需单独检索，任一匹配时最多选 8 个");
                return;
            }
            SearchFilters result = new SearchFilters(required, all.isChecked(), blocked, title.getText().toString(),
                    author.getText().toString(), block.getText().toString(), read.isChecked(), favorites.isChecked());
            dialog.dismiss();
            apply.accept(result.active() ? result : SearchFilters.NONE);
        });
    }

    private void note(String text) {
        TextView label = new TextView(activity);
        label.setTextColor(palette.accent());
        label.setTextSize(13);
        label.setText(text);
        label.setPadding(0, dp(8), 0, 0);
        form.addView(label);
    }

    private EditText field(String name, String hint, String value) {
        note(name);
        EditText edit = new EditText(activity);
        edit.setHint(hint);
        edit.setContentDescription(name);
        edit.setSingleLine(true);
        edit.setTextSize(15);
        edit.setTextColor(palette.text());
        edit.setHintTextColor(palette.secondary());
        edit.setPadding(dp(12), dp(4), dp(10), dp(4));
        edit.setMinHeight(dp(48));
        edit.setBackground(ReaderUi.input(activity, palette.paper()));
        edit.setText(value);
        form.addView(edit);
        return edit;
    }

    private RadioButton option(RadioGroup group, String text) {
        RadioButton option = new RadioButton(activity);
        option.setId(View.generateViewId());
        option.setTextSize(14);
        option.setText(text);
        option.setMinHeight(dp(48));
        group.addView(option, new RadioGroup.LayoutParams(0, -2, 1));
        return option;
    }

    private CheckBox check(String text, boolean checked) {
        CheckBox choice = new CheckBox(activity);
        choice.setTextSize(14);
        choice.setText(text);
        choice.setChecked(checked);
        choice.setMinHeight(dp(48));
        return choice;
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
