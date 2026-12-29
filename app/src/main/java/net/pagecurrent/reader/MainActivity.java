package net.pagecurrent.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.Editable;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    static final int BG = 0xff111019;
    static final int PANEL = 0xff1e1b2a;
    static final int STROKE = 0xff3a344b;
    static final int MUTED = 0xffb0a9c0;
    static final int INK = 0xfff6f2fc;
    static final int GREEN = 0xffd4f49c;
    static final int VIOLET = 0xffd6c7ff;
    private static final int SURFACE_LOW = 0xff171521;
    private static final int SELECTED = 0xff353045;
    private static final String[] MODES = {"all", "title", "tag", "author", "work", "character", "id"};
    private static final String[] MODE_NAMES = {"全站", "名称", "标签", "作者", "作品", "角色", "JM ID"};
    private static final String[] ORDERS = {"tf", "mr", "mv", "mp", ReaderStore.Query.PERSONAL};
    private static final String[] ORDER_NAMES = {"最多点赞", "最新发布", "最多浏览", "图片最多", "为你推荐"};
    private static final int PERSONAL_ORDER = ORDERS.length - 1;
    private static final String[] PERIODS = {"a", "t", "w", "m"};
    private static final String[] PERIOD_NAMES = {"全部时间", "今天", "本周", "本月"};
    private static final int SAVE_PDF = 42;
    private static final int[] READER_RANGES = {0, 2, 5, 10, 20, -1};
    private static final String[] READER_RANGE_LABELS = {"仅当前可见", "后 2 页", "后 5 页", "后 10 页", "后 20 页", "全册"};
    private static final int[] CACHE_DAYS = {7, 14, 30, 60, 90, 180, 0};
    private static final String[] CACHE_DAY_LABELS = {"7 天", "14 天", "30 天", "60 天", "90 天", "180 天", "不自动清理"};
    private static final String[] CACHE_TYPES = {"展示首图", "目录与章节信息", "正文图片"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = new java.util.concurrent.ThreadPoolExecutor(2, 2, 0,
            java.util.concurrent.TimeUnit.MILLISECONDS, new java.util.concurrent.ArrayBlockingQueue<>(24));
    private final ExecutorService exports = Executors.newSingleThreadExecutor();
    private final ExecutorService cacheWork = Executors.newSingleThreadExecutor();
    private final List<ReaderStore.Book> results = new ArrayList<>();
    private final Set<String> resultIds = new HashSet<>();
    private final java.util.ArrayDeque<Runnable> backStack = new java.util.ArrayDeque<>();
    private final Map<String, Integer> panelOffsets = new HashMap<>();
    private ScrollView activePanel;
    private String activePanelKey;
    private Integer readerFooterOffset;
    private final List<ReaderRepository.Ticket> preload = new ArrayList<>();
    private final Map<String, ReaderRepository.Ticket> offlinePages = new HashMap<>();
    private final List<ReaderRepository.Ticket> relatedImages = new ArrayList<>();
    private final Map<String, SearchFilters> shelfFilters = new HashMap<>();
    private final Map<String, String> libraryFilters = new HashMap<>();
    private final Map<String, TextView> offlineLabels = new HashMap<>();
    private final List<CoverThumbnail> favoriteCovers = new ArrayList<>();
    private final Rect coverBounds = new Rect();
    private ReaderStore store;
    private ReaderRepository repo;
    private PdfExport pdf;
    private OfflineDownloads offline;
    private FrameLayout frame;
    private LinearLayout root;
    private PageStrip strip;
    private String screen = "";
    private String returnScreen = "discover";
    private String libraryTab = "favorites";
    private ReaderStore.Query query = ReaderStore.Query.HOME;
    private SearchSession searchSession;
    private int emptyPages;
    private int mode;
    private int order;
    private int period;
    private String draft = "";
    private int next = 1;
    private int lastRequest;
    private int searchPosition;
    private int searchOffset;
    private boolean searching;
    private boolean searchFailed;
    private String searchFailureHint = "";
    private boolean showingSnapshot;
    private ReaderRepository.SearchPage pendingRefresh;
    private boolean personalFallback;
    private boolean personalDirty;
    private boolean readerResumed;
    private int visibleReadingMillis;
    private boolean cacheChanging;
    private long lastSweep;
    private ReaderRepository.Ticket searchJob;
    private ReaderRepository.Ticket albumJob;
    private ReaderRepository.Ticket relatedJob;
    private ReaderRepository.Album album;
    private ReaderStore.Book opening;
    private ReaderRepository.Plan plan;
    private ReaderRepository.Album incoming;
    private final Map<Integer, ReaderRepository.ChapterPages> received = new HashMap<>();
    private final Set<Integer> missing = new HashSet<>();
    private final Set<Integer> retrying = new HashSet<>();
    private final Set<String> queuedPages = new HashSet<>();
    private int chapterCursor;
    private int chaptersReady;
    private ReaderStore.Progress resumeAt;
    private TextView openingStatus;
    private TextView paging;
    private TextView discoverNote;
    private TextView readingPosition;
    private TextView exportButton;
    private TextView preloadStatus;
    private LinearLayout readerMetadata;
    private android.widget.ProgressBar readerProgress;
    private android.widget.ProgressBar discoveryLoading;
    private int discoveryWidth;
    private int discoveryHeight;
    private LinearLayout relatedPanel;
    private LinearLayout relatedFooter;
    private List<ReaderStore.Book> relatedBooks = java.util.Collections.emptyList();
    private LinearLayout readerBar;
    private LinearLayout readerControls;
    private int loadedPages;
    private int failedPages;
    private int preloadNext;
    private boolean preloadLowSpace;
    private boolean readerChrome = true;
    private boolean preloadWhole;
    private String cacheFilter = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new ReaderStore(this);
        query = store.recommendation();
        searchSession = new SearchSession(query, store);
        order = index(ORDERS, query.order());
        period = index(PERIODS, query.period());
        repo = new ReaderRepository(this, store.workers(), store.autoWorkers(), store.cacheDays());
        offline = new OfflineDownloads(repo, store, cacheWork, this::offlineChanged);
        pdf = new PdfExport(this, repo, exports, this::exportChanged);
        if (state != null) pdf.restore(state);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(android.view.WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, keyboard.bottom));
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        setContentView(frame);
        if (!store.accepted() || !store.noticeAccepted()) { welcome(); return; }
        if (state != null && state.containsKey("reader.book")) {
            try {
                returnScreen = state.getString("reader.return", "discover");
                openBook(ReaderStore.Book.read(new org.json.JSONObject(state.getString("reader.book"))), false);
                return;
            } catch (org.json.JSONException ignored) {}
        }
        discover();
        loadSearch(true);
    }

    private void welcome() {
        reset("welcome");
        LinearLayout column = panelScroll();
        LinearLayout introduction = insetColumn(19, 16, 16);
        introduction.setGravity(Gravity.CENTER_VERTICAL);
        introduction.setMinimumHeight(dp(126));
        introduction.addView(label(getString(R.string.brand_chinese), 42, INK, true));
        introduction.addView(label(getString(R.string.brand_full_name), 12, VIOLET, true));
        column.addView(lunarPanel(introduction));
        gap(column, 22);
        column.addView(label(getString(R.string.welcome_age), 15, MUTED, false));
        gap(column, 16);
        addCard(column, getString(R.string.license_title), getString(R.string.license_notice), this::showLicense);
        column.addView(button(getString(R.string.welcome_accept), true, () -> {
            store.acceptNotice(); offline.active(true); discover(); loadSearch(true);
        }));
        gap(column, 8);
        column.addView(button("退出", false, this::finish));
    }

    private void discover() {
        reset("discover");
        discoveryWidth = getResources().getConfiguration().screenWidthDp;
        discoveryHeight = getResources().getConfiguration().screenHeightDp;
        LinearLayout header = insetColumn(18, 12, 10);
        root.addView(header);
        View masthead = discoveryMasthead();
        header.addView(masthead);
        gap(header, 9);
        LinearLayout inputRow = row();
        inputRow.setPadding(dp(12), dp(4), dp(4), dp(4));
        if (!backStack.isEmpty()) {
            TextView back = button("‹", false, this::onBackPressed);
            back.setContentDescription("返回");
            inputRow.addView(back, new LinearLayout.LayoutParams(dp(42), dp(44)));
        }
        inputRow.setBackground(shape(PANEL, 21, STROKE));
        inputRow.addView(icon(R.drawable.ic_search, MUTED), new LinearLayout.LayoutParams(dp(20), dp(20)));
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(15);
        input.setHint("名称/标签/ID");
        input.setContentDescription("名称、标签或 JM ID");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setPadding(dp(8), 0, dp(8), 0);
        input.setBackgroundColor(Color.TRANSPARENT);
        input.setText(draft);
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                draft = text.toString();
                if (order == PERSONAL_ORDER && !draft.trim().isEmpty()) {
                    order = 0;
                    TextView chip = findViewById(R.id.discover_order);
                    if (chip != null) chip.setText(ORDER_NAMES[order]);
                }
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        inputRow.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1));
        TextView history = button("历史", false, this::searchHistory);
        history.setContentDescription("搜索历史");
        history.setTextSize(13);
        history.setTextColor(VIOLET);
        history.setBackground(touch(Color.TRANSPARENT, 14, 0));
        inputRow.addView(history, new LinearLayout.LayoutParams(dp(48), dp(48)));
        inputRow.addView(button("搜索", true, () -> submit(input)), new LinearLayout.LayoutParams(dp(60), dp(48)));
        input.setOnFocusChangeListener((view, focused) ->
                masthead.setVisibility(focused ? View.GONE : View.VISIBLE));
        input.setOnEditorActionListener((view, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) { submit(input); return true; }
            return false;
        });
        boolean shortWideWindow = discoveryHeight < 420 && discoveryWidth >= 540;
        if (!shortWideWindow) {
            header.addView(inputRow);
            gap(header, 8);
        }
        LinearLayout filters = row();
        TextView modeChip = chip(MODE_NAMES[mode], () -> choose("搜索范围", MODE_NAMES, mode, selected -> {
            mode = selected;
            ((TextView) filters.getChildAt(0)).setText(MODE_NAMES[mode]);
        }));
        TextView orderChip = chip(ORDER_NAMES[order], () -> {
            boolean recommendation = draft.trim().isEmpty() && !query.filters().hasSearchTerm();
            String[] choices = recommendation ? ORDER_NAMES : Arrays.copyOf(ORDER_NAMES, PERSONAL_ORDER);
            choose("排序", choices, order, selected -> {
                order = selected;
                if (draft.trim().isEmpty()) updateRecommendation();
                else ((TextView) filters.getChildAt(2)).setText(ORDER_NAMES[order]);
            });
        });
        orderChip.setId(R.id.discover_order);
        TextView periodChip = chip(PERIOD_NAMES[period], () -> {
            boolean recommendation = draft.trim().isEmpty() && !query.filters().hasSearchTerm();
            choose(recommendation ? "推荐时段（按浏览量）" : "时间范围", PERIOD_NAMES, period, selected -> {
                period = selected;
                if (recommendation) {
                    if (selected != 0) order = index(ORDERS, "mv");
                    updateRecommendation();
                } else if (draft.trim().isEmpty()) updateRecommendation();
                else ((TextView) filters.getChildAt(4)).setText(PERIOD_NAMES[period]);
            });
        });
        filters.addView(modeChip, weight()); space(filters, 6); filters.addView(orderChip, weight());
        space(filters, 6); filters.addView(periodChip, weight());
        if (shortWideWindow) {
            LinearLayout tools = row();
            tools.addView(inputRow, weight());
            space(tools, 8);
            tools.addView(filters, weight());
            header.addView(tools);
        } else header.addView(filters);
        gap(header, 4);
        LinearLayout summary = row();
        summary.addView(label(query.isHome() ? "推荐" : "搜索结果", 18, INK, true));
        space(summary, 10);
        discoverNote = label(discoverNote(), 12, VIOLET, true);
        discoverNote.setMaxLines(2);
        discoverNote.setEllipsize(TextUtils.TruncateAt.END);
        discoverNote.setOnClickListener(view -> discoveryFilters(input));
        summary.addView(discoverNote, weight());
        space(summary, 6);
        summary.addView(filterButton(query.filters(), () -> discoveryFilters(input)));
        header.addView(summary);

        strip = new PageStrip(this, repo, decoder, new PageStrip.Source() {
            @Override public int size() { return results.size(); }
            @Override public List<String> tags(int position) { return results.get(position).tags(); }
            @Override public void searchTag(String tag) { MainActivity.this.searchTag(tag); }
            @Override public PageStrip.Tile tile(int position) {
                ReaderStore.Book book = results.get(position);
                return new PageStrip.Tile(book.title(), metadataLine(book), "JM " + book.id(), ReaderRepository.Media.preview(book.id()));
            }
        }, true, store.previews(), store.columns(), store.columns() * store.previewRows(),
                position -> openBook(results.get(position)), this::discoveryWindow);
        FrameLayout catalogue = new FrameLayout(this);
        catalogue.addView(strip, new FrameLayout.LayoutParams(-1, -1));
        discoveryLoading = new android.widget.ProgressBar(this);
        discoveryLoading.setIndeterminateTintList(ColorStateList.valueOf(VIOLET));
        discoveryLoading.setContentDescription("正在加载作品");
        catalogue.addView(discoveryLoading, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        root.addView(catalogue, flexible());
        paging = label("", 13, MUTED, false);
        paging.setGravity(Gravity.CENTER);
        paging.setPadding(dp(12), dp(8), dp(12), dp(8));
        paging.setBackground(touch(SURFACE_LOW, 0, 0));
        paging.setOnClickListener(view -> {
            if (pendingRefresh != null) {
                ReaderRepository.SearchPage page = pendingRefresh;
                pendingRefresh = null;
                searchPosition = 0;
                searchOffset = 0;
                applyFirstPage(page);
                if (strip != null) strip.jump(0, 0);
                updatePaging();
            } else if (!searching && discoveryNeedsRefresh()) startQuery(query, false);
            else if (!searching && (next != 0 || searchFailed)) loadSearch(true);
            else if (!searching && results.isEmpty() && query.filters().active()) discoveryFilters(input);
        });
        root.addView(paging);
        nav("discover");
        if (!results.isEmpty()) strip.jump(Math.min(searchPosition, results.size() - 1), searchOffset);
        updatePaging();
    }

    private View discoveryMasthead() {
        boolean compact = discoveryHeight < 420;
        List<ReaderStore.Progress> history = query.isHome() ? store.reading() : java.util.Collections.emptyList();
        if (!query.isHome() || (compact && history.isEmpty())) {
            LinearLayout identity = row();
            identity.addView(label(getString(R.string.brand_chinese), 24, INK, true));
            identity.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
            identity.addView(label(getString(R.string.brand_wordmark), 11, VIOLET, true));
            return identity;
        }
        int inset = compact ? 4 : 10;
        LinearLayout content = insetColumn(15, inset, inset);
        content.setMinimumHeight(dp(compact ? 48 : 90));
        content.setGravity(Gravity.CENTER_VERTICAL);
        if (history.isEmpty()) {
            content.addView(label(getString(R.string.brand_chinese), 32, INK, true));
            TextView mark = label(getString(R.string.brand_wordmark), 11, VIOLET, true);
            mark.setLetterSpacing(.18f);
            content.addView(mark);
            return lunarPanel(content);
        }
        ReaderStore.Progress last = history.get(0);
        TextView resume = label("继续阅读 · " + last.book().title(), 14, GREEN, true);
        resume.setSingleLine(true);
        resume.setEllipsize(TextUtils.TruncateAt.END);
        resume.setPadding(0, dp(3), 0, dp(2));
        resume.setShadowLayer(dp(2), 0, dp(1), Color.BLACK);
        TextView brand = label(getString(R.string.brand_chinese), 17, INK, true);
        TextView page = label("第 " + (last.page() + 1) + " / " + last.total() + " 页", 11, VIOLET, false);
        if (compact) {
            LinearLayout line = row();
            line.addView(brand);
            space(line, 12);
            line.addView(resume, weight());
            space(line, 8);
            line.addView(page);
            content.addView(line);
        } else {
            content.addView(brand);
            content.addView(resume, new LinearLayout.LayoutParams(-1, -2));
            content.addView(page);
        }
        CoverThumbnail cover = new CoverThumbnail(last.book().id(), Math.max(1, discoveryWidth - 36), true);
        FrameLayout banner = lunarPanel(content, cover);
        banner.setForeground(touch(Color.TRANSPARENT, 22, 0));
        banner.setOnClickListener(view -> openBook(last.book()));
        banner.setContentDescription(resume.getText() + "，第 " + (last.page() + 1) + " 页");
        resume.setOnClickListener(view -> banner.performClick());
        resume.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return banner;
    }

    private TextView filterButton(SearchFilters value, Runnable action) {
        TextView button = button(value.active() ? "已筛选" : "筛选", false, action);
        button.setTextSize(13);
        button.setMinWidth(dp(58));
        button.setMinHeight(dp(40));
        button.setTextColor(value.active() ? GREEN : VIOLET);
        button.setBackground(touch(value.active() ? SELECTED : SURFACE_LOW, 14, value.active() ? GREEN : STROKE));
        button.setContentDescription(value.active() ? "修改筛选，" + value.summary() : "筛选作品");
        return button;
    }

    private List<String> suggestions(List<ReaderStore.Book> books) {
        Map<String, String> labels = new java.util.LinkedHashMap<>();
        Map<String, Integer> counts = new HashMap<>();
        for (ReaderStore.Book book : books) {
            for (String tag : book.tags()) {
                String key = SearchFilters.key(tag);
                if (key.isEmpty()) continue;
                labels.putIfAbsent(key, tag);
                counts.merge(key, 1, Integer::sum);
            }
        }
        List<String> ranked = new ArrayList<>(labels.keySet());
        ranked.sort((a, b) -> Integer.compare(counts.get(b), counts.get(a)));
        List<String> options = new ArrayList<>();
        for (String key : ranked.subList(0, Math.min(24, ranked.size()))) options.add(labels.get(key));
        return options;
    }

    private void discoveryFilters(EditText input) {
        hideKeyboard(input);
        String term = draft.trim();
        boolean useTag = !term.isEmpty() && MODES[mode].equals("tag");
        SearchFilters value = query.filters();
        if (useTag) value = value.withIncluded(SearchFilters.parse(term));
        List<ReaderStore.Book> candidates = new ArrayList<>(results);
        candidates.addAll(store.favorites());
        for (ReaderStore.Progress progress : store.reading()) candidates.add(progress.book());
        new FilterDialog(this).show(value, suggestions(candidates), true, !term.isEmpty() && !useTag,
                filters -> submit(input, useTag ? "" : term, filters));
    }

    private void submit(EditText input) {
        String term = draft.trim();
        if (MODES[mode].equals("tag") && !term.isEmpty()
                && (query.filters().active() || SearchFilters.parse(term).size() > 1)) {
            discoveryFilters(input);
            return;
        }
        submit(input, term, query.filters());
    }

    private void submit(EditText input, String term, SearchFilters filters) {
        if (term.matches("(?i)JM\\s*[0-9]+")) mode = index(MODES, "id");
        if (!term.isEmpty() && MODES[mode].equals("id") && !term.matches("(?i)(?:JM\\s*)?[0-9]+")) {
            input.setError("请输入数字编号，例如 JM 12345");
            return;
        }
        hideKeyboard(input);
        input.clearFocus();
        runSearch(term, filters);
    }

    private void updateRecommendation() {
        runSearch("", query.filters());
    }

    private void runSearch(String term, SearchFilters filters) {
        String sort = ORDERS[order];
        String time = PERIODS[period];
        boolean browse = term.isEmpty() && !filters.hasSearchTerm();
        if (browse && !sort.equals("mv")) time = "a";
        if (!browse && sort.equals(ReaderStore.Query.PERSONAL)) sort = "tf";
        if (term.isEmpty() && !filters.all() && filters.include().size() > 8) {
            toast("任一匹配超过 8 个标签，请输入关键词或减少标签");
            return;
        }
        ReaderStore.Query updated = new ReaderStore.Query(term, term.isEmpty() ? "all" : MODES[mode], sort, time, filters);
        if (query.isHome() && !updated.isHome()) openSearch(updated);
        else startQuery(updated);
    }

    private String historySummary(ReaderStore.Query item) {
        String scope = item.text().isEmpty() && item.filters().hasSearchTerm() ? item.sources().get(0).mode() : item.mode();
        String summary = MODE_NAMES[index(MODES, scope)] + "  ·  " + ORDER_NAMES[index(ORDERS, item.order())]
                + "  ·  " + PERIOD_NAMES[index(PERIODS, item.period())];
        return item.text().isEmpty() || !item.filters().active() ? summary : summary + "\n" + item.filters().summary();
    }

    private void searchHistory() {
        hideKeyboard(root);
        ScrollView scroll = new ScrollView(this);
        LinearLayout entries = insetColumn(16, 8, 4);
        scroll.addView(entries);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("搜索历史").setView(scroll)
                .setNegativeButton("关闭", null)
                .setPositiveButton("查看全部", (d, which) -> navigate(() -> {
                    libraryTab = "queries";
                    libraryFilters.remove(libraryTab);
                    library();
                }))
                .setNeutralButton("清空", null).show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
                confirm("清空搜索历史？", "不会清除收藏或观看历史。", () -> {
                    store.clear("queries");
                    renderRecent(dialog, entries);
                }));
        renderRecent(dialog, entries);
    }

    private void renderRecent(AlertDialog dialog, LinearLayout entries) {
        entries.removeAllViews();
        List<ReaderStore.Query> items = store.searches();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(!items.isEmpty());
        if (items.isEmpty()) entries.addView(label("还没有搜索记录。搜索后可在这里一键重搜。", 14, MUTED, false));
        for (ReaderStore.Query item : items.subList(0, Math.min(items.size(), 10))) {
            LinearLayout line = row();
            line.setBackground(touch(PANEL, 14, STROKE));
            line.setFocusable(true);
            line.setOnClickListener(view -> { dialog.dismiss(); openSearch(item); });
            LinearLayout content = insetColumn(12, 10, 10);
            TextView title = label(item.label(), 15, INK, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            content.addView(title);
            gap(content, 4);
            content.addView(label(historySummary(item), 12, MUTED, false));
            line.addView(content, weight());
            TextView remove = button("×", false, () -> {
                store.forget(item);
                renderRecent(dialog, entries);
            });
            remove.setBackground(touch(Color.TRANSPARENT, 14, 0));
            remove.setContentDescription("删除搜索记录 " + item.label());
            line.addView(remove, new LinearLayout.LayoutParams(dp(48), dp(48)));
            entries.addView(line);
            gap(entries, 7);
        }
    }

    private void startQuery(ReaderStore.Query value) {
        startQuery(value, true);
    }

    private void startQuery(ReaderStore.Query value, boolean remember) {
        hideKeyboard(root);
        if (searchJob != null) searchJob.cancel();
        if (strip != null) { strip.dispose(); strip = null; }
        query = value;
        searchSession = new SearchSession(value, store);
        draft = value.text();
        mode = index(MODES, value.mode());
        order = index(ORDERS, value.order());
        period = index(PERIODS, value.period());
        searching = false; searchFailed = false; showingSnapshot = false; personalFallback = false;
        pendingRefresh = null;
        results.clear(); resultIds.clear();
        next = 1; lastRequest = 0; searchPosition = 0; searchOffset = 0;
        if (value.isHome()) store.recommendation(value);
        else if (remember) store.remember(value);
        if (value.order().equals(ReaderStore.Query.PERSONAL)) personalDirty = false;
        discover();
        loadSearch(true);
    }

    private void discoveryWindow() {
        if (!screen.equals("discover") || strip == null) return;
        if (strip.first() >= 0) { searchPosition = strip.first(); searchOffset = strip.offset(); }
        if (strip.consumeForwardScroll() && !discoveryNeedsRefresh() && !searchFailed
                && strip.last() >= 0 && strip.last() >= results.size() - 2) {
            loadSearch(false);
        }
    }

    private void loadSearch(boolean manual) {
        loadSearch(manual, true);
    }

    private void loadSearch(boolean manual, boolean newBatch) {
        if (searching || pendingRefresh != null || (next == 0 && !searchFailed)
                || (!manual && (searchFailed || results.isEmpty()))) return;
        boolean retry = searchFailed;
        int requested = retry ? lastRequest : next;
        searching = true;
        searchFailed = false;
        updatePaging();
        boolean personal = query.order().equals(ReaderStore.Query.PERSONAL);
        List<ReaderStore.Book> favorites = personal ? store.favorites() : java.util.Collections.emptyList();
        String activity = personal ? store.recommendationActivity() : "[]";
        if (newBatch) emptyPages = 0;
        int previousSize = results.size();
        searchJob = searchSession.load(repo, requested, favorites, activity, retry, page -> {
            showingSnapshot = true;
            applyFirstPage(page);
            updatePaging();
        }, (page, error) -> {
            searching = false;
            lastRequest = requested;
            if (error != null) {
                searchFailed = true;
                searchFailureHint = networkHint(error);
            }
            else if (requested == 1) {
                boolean awayFromTop = searchPosition > 0 || searchOffset != 0
                        || (strip != null && strip.getScrollState() != PageStrip.SCROLL_STATE_IDLE);
                if (showingSnapshot && awayFromTop && !results.equals(page.items())) pendingRefresh = page;
                else applyFirstPage(page);
            }
            else {
                personalFallback = page.fallback();
                next = page.next();
                int before = results.size();
                for (ReaderStore.Book book : page.items()) if (resultIds.add(book.id())) results.add(book);
                if (screen.equals("discover") && strip != null && results.size() != before) strip.appended(before, results.size() - before);
            }
            showingSnapshot = false;
            updatePaging();
            if (error == null && query.filters().active() && pendingRefresh == null && next > 0
                    && screen.equals("discover") && results.size() == previousSize && ++emptyPages < 3) {
                loadSearch(true, false);
            }
        });
    }

    private void applyFirstPage(ReaderRepository.SearchPage page) {
        personalFallback = page.fallback();
        next = page.next();
        if (results.equals(page.items())) return;
        boolean replacing = !results.isEmpty();
        results.clear();
        resultIds.clear();
        for (ReaderStore.Book book : page.items()) if (resultIds.add(book.id())) results.add(book);
        if (screen.equals("discover") && strip != null) {
            if (replacing) strip.replaced();
            else strip.appended(0, results.size());
        }
    }

    private void updatePaging() {
        if (!screen.equals("discover") || paging == null) return;
        discoveryLoading.setVisibility(searching && results.isEmpty() ? View.VISIBLE : View.GONE);
        discoverNote.setText(discoverNote());
        if (pendingRefresh != null) paging.setText("推荐或搜索结果有更新 · 点此刷新");
        else if (searching && showingSnapshot) paging.setText("正在刷新 · 已显示上次结果");
        else if (searching) paging.setText("正在加载第 " + next + " 页…");
        else if (searchFailed) {
            String failure = searchFailureHint.isEmpty()
                    ? (results.isEmpty() ? "无法连接漫画来源" : "更新失败") : searchFailureHint;
            paging.setText(failure + (results.isEmpty() ? "" : " · 正在显示已有结果") + " · 点此重试");
        }
        else if (discoveryNeedsRefresh()) paging.setText("推荐或筛选有更新 · 点此刷新");
        else if (next == 0 && results.isEmpty() && query.filters().active()) paging.setText("没有匹配结果 · 点此调整筛选");
        else if (next == 0) paging.setText(results.isEmpty() ? (query.text().isEmpty()
                ? "没有推荐结果 · 试试其他排序或时段" : "没有匹配结果 · 试试其他关键词") : "已显示全部结果");
        else if (results.isEmpty() && lastRequest != 0) paging.setText("当前批次无匹配 · 点此继续查找");
        else paging.setText("继续加载 · 第 " + next + " 页　↓");
    }

    private String discoverNote() {
        if (query.filters().active()) {
            String summary = query.filters().summary();
            return personalFallback ? "点赞榜兜底 · " + summary : summary;
        }
        if (query.order().equals(ReaderStore.Query.PERSONAL)) {
            return personalFallback ? "暂无相似项 · 显示点赞榜"
                    : store.learnRecommendations() ? "随阅读与收藏更新" : "根据你的收藏";
        }
        return query.text().isEmpty() ? ORDER_NAMES[index(ORDERS, query.order())] + " · "
                + PERIOD_NAMES[index(PERIODS, query.period())] : query.text();
    }

    private static String networkHint(Exception failure) {
        String message = failure == null ? null : failure.getMessage();
        if (message == null) return "";
        if (message.contains("NetworkFailure: PROXY")) return "系统代理连接失败";
        if (message.contains("NetworkFailure: TLS")) return "安全连接校验失败";
        if (message.contains("NetworkFailure: TIMEOUT")) return "漫画来源响应超时";
        if (message.contains("NetworkFailure: CONNECTION")) return "无法连接漫画来源";
        if (message.contains("NetworkFailure: UPSTREAM")) return "漫画来源暂时无法返回数据";
        return "";
    }

    private void library() {
        reset("library");
        LinearLayout column = panelScroll();
        ((ScrollView) column.getParent()).setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            for (CoverThumbnail cover : favoriteCovers) syncFavoriteCover(cover);
        });
        column.addView(label("我的书架", 30, INK, true));
        gap(column, 16);
        LinearLayout tabs = row();
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        String[] keys = {"favorites", "reading", "queries", "offline"};
        String[] labels = {"收藏", "观看历史", "搜索历史", "离线"};
        for (int position = 0; position < keys.length; position++) {
            String key = keys[position];
            if (position != 0) space(tabs, 3);
            boolean active = libraryTab.equals(key);
            TextView tab = button(labels[position], false, () -> {
                if (!libraryTab.equals(key)) { libraryTab = key; library(); }
            });
            tab.setTextSize(13);
            tab.setPadding(dp(6), dp(5), dp(6), dp(5));
            tab.setSingleLine(true);
            tab.setMinWidth(dp(48));
            tab.setTextColor(active ? VIOLET : MUTED);
            tab.setBackground(touch(active ? SELECTED : Color.TRANSPARENT, 14, 0));
            tab.setSelected(active);
            tabs.addView(tab, new LinearLayout.LayoutParams(-2, -2, 1));
        }
        android.widget.HorizontalScrollView tabStrip = new android.widget.HorizontalScrollView(this);
        tabStrip.setFillViewport(true);
        tabStrip.setHorizontalScrollBarEnabled(false);
        tabStrip.setBackground(shape(SURFACE_LOW, 18, STROKE));
        tabStrip.setClipToOutline(true);
        tabStrip.addView(tabs, new FrameLayout.LayoutParams(-2, -2));
        column.addView(tabStrip);
        gap(column, 10);
        LinearLayout entries = insetColumn(0, 0, 0);
        String hint = libraryTab.equals("queries") ? "筛选关键词、搜索范围或排序" : "筛选标题、标签或 JM ID";
        filterBox(column, hint, libraryFilters.getOrDefault(libraryTab, ""), value -> {
            libraryFilters.put(libraryTab, value);
            renderLibrary(entries, value);
        });
        if (!libraryTab.equals("queries")) {
            gap(column, 6);
            SearchFilters current = shelfFilters.getOrDefault(libraryTab, SearchFilters.NONE);
            LinearLayout options = row();
            TextView note = label(current.active() ? current.summary() : "按标签、标题或作者筛选", 12, MUTED, false);
            note.setMaxLines(2);
            note.setEllipsize(TextUtils.TruncateAt.END);
            options.addView(note, weight());
            options.addView(filterButton(current, () -> {
                hideKeyboard(root);
                List<ReaderStore.Book> items = new ArrayList<>();
                if (libraryTab.equals("favorites")) items.addAll(store.favorites());
                else if (libraryTab.equals("offline")) {
                    for (ReaderStore.Offline item : store.offline()) items.add(item.book());
                } else for (ReaderStore.Progress item : store.reading()) items.add(item.book());
                new FilterDialog(this).show(current, suggestions(items), false, false, selected -> {
                    shelfFilters.put(libraryTab, selected);
                    library();
                });
            }));
            column.addView(options);
        }
        gap(column, 10);
        column.addView(entries);
        renderLibrary(entries, libraryFilters.getOrDefault(libraryTab, ""));
        nav("library");
        restorePanelPosition();
    }

    private boolean matchesBook(LocalFilter filter, ReaderStore.Book book) {
        return filter.matches(book.title() + " JM " + book.id() + " JM" + book.id() + " "
                + book.author() + " " + TextUtils.join(" ", book.tags()));
    }

    private String metadataLine(ReaderStore.Book book) {
        return book.author().isEmpty() ? "" : "作者：" + book.author();
    }

    private void addTags(LinearLayout parent, ReaderStore.Book book) {
        if (book.tags().isEmpty()) return;
        TagStrip tags = new TagStrip(this, this::searchTag);
        tags.bind(book.tags());
        tags.setPadding(0, dp(5), 0, 0);
        parent.addView(tags);
    }

    private void renderLibrary(LinearLayout column, String query) {
        column.removeAllViews();
        offlineLabels.clear();
        favoriteCovers.clear();
        LocalFilter filter = new LocalFilter(query);
        SearchFilters advanced = shelfFilters.getOrDefault(libraryTab, SearchFilters.NONE);
        boolean filtered = advanced.active() || !query.trim().isEmpty();
        int count = 0;
        if (libraryTab.equals("favorites")) {
            List<ReaderStore.Book> books = store.favorites();
            if (books.isEmpty() && !filtered) emptyShelf(column, "还没有收藏", "在作品阅读页点亮星标，即可收藏。");
            for (ReaderStore.Book book : books) {
                if (!matchesBook(filter, book) || !advanced.matches(book)) continue;
                count++;
                String metadata = metadataLine(book);
                LinearLayout card = favoriteCard(column, book, "JM " + book.id()
                        + (metadata.isEmpty() ? "" : "  ·  " + metadata));
                card.setOnLongClickListener(view -> {
                    confirm("移出收藏？", book.title(), () -> {
                        store.toggle(book); personalDirty = true; renderLibrary(column, query);
                    });
                    return true;
                });
            }
        } else if (libraryTab.equals("reading")) {
            List<ReaderStore.Progress> entries = store.reading();
            if (entries.isEmpty() && !filtered) emptyShelf(column, "还没有观看历史", "阅读过的作品会记录进度。");
            for (ReaderStore.Progress entry : entries) {
                if (!matchesBook(filter, entry.book()) || !advanced.matches(entry.book())) continue;
                count++;
                LinearLayout card = addCard(column, entry.book().title(), "继续阅读  ·  第 " + (entry.page() + 1)
                        + " / " + entry.total() + " 页", () -> openBook(entry.book()));
                addTags(card, entry.book());
                gap(card, 10);
                android.widget.ProgressBar progress = progressLine();
                progress.setMax(Math.max(1, entry.total()));
                progress.setProgress(entry.page() + 1);
                progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                card.addView(progress, new LinearLayout.LayoutParams(-1, dp(3)));
                card.setOnLongClickListener(view -> {
                    confirm("移除此条观看历史？", entry.book().title(),
                            () -> {
                                store.forget(entry);
                                store.forgetRecommendationActivity(entry.book().id());
                                personalDirty = true;
                                renderLibrary(column, query);
                            });
                    return true;
                });
            }
            if (!entries.isEmpty() && !filtered) column.addView(button("清空观看历史", false,
                    () -> confirm("清空观看历史？", "续读位置与推荐行为记录也会从本机移除。",
                            () -> {
                                store.clear("reading");
                                store.clearRecommendationActivity();
                                personalDirty = true;
                                renderLibrary(column, query);
                            })));
        } else if (libraryTab.equals("offline")) {
            List<ReaderStore.Offline> items = store.offline();
            if (items.isEmpty() && !filtered) emptyShelf(column, "暂无离线作品", "在阅读页点按“离线”，即可保存全册。");
            for (ReaderStore.Offline item : items) {
                ReaderStore.Book book = item.book();
                if (!matchesBook(filter, book) || !advanced.matches(book)) continue;
                count++;
                LinearLayout card = addCard(column, book.title(), "JM " + book.id(), () -> openBook(book));
                addTags(card, book);
                TextView action = button("离线状态", false, () -> offlineActions(book));
                action.setTextSize(12);
                action.setTextColor(VIOLET);
                action.setBackground(touch(SELECTED, 12, 0));
                offlineLabels.put(book.id(), action);
                gap(card, 9);
                card.addView(action);
            }
            offlineChanged();
        } else {
            List<ReaderStore.Query> queries = store.searches();
            if (queries.isEmpty() && query.trim().isEmpty()) emptyShelf(column, "还没有搜索记录", "发起搜索后，可以从这里一键重搜。");
            for (ReaderStore.Query item : queries) {
                String summary = historySummary(item);
                if (!filter.matches(item.label() + " " + summary)) continue;
                count++;
                LinearLayout card = addCard(column, item.label(), summary, () -> openSearch(item));
                card.setOnLongClickListener(view -> {
                    confirm("移除此条搜索历史？", item.label(),
                            () -> { store.forget(item); renderLibrary(column, query); });
                    return true;
                });
            }
            if (!queries.isEmpty() && query.trim().isEmpty()) column.addView(button("清空搜索历史", false,
                    () -> confirm("清空搜索历史？", "不会清除收藏或观看历史。",
                            () -> { store.clear("queries"); renderLibrary(column, query); })));
        }
        if (count == 0 && filtered) addCard(column, "没有匹配记录", "换个关键词，或重置筛选条件。", null);
    }

    private LinearLayout favoriteCard(LinearLayout parent, ReaderStore.Book book, String summary) {
        LinearLayout card = row();
        card.setPadding(dp(9), dp(8), dp(12), dp(8));
        card.setBackground(touch(PANEL, 19, STROKE));
        card.setFocusable(true);
        card.setOnClickListener(view -> openBook(book));
        CoverThumbnail cover = new CoverThumbnail(book.id(), 48, false);
        card.addView(cover, new LinearLayout.LayoutParams(dp(48), dp(70)));
        favoriteCovers.add(cover);
        cover.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                syncFavoriteCover(cover));

        space(card, 12);
        LinearLayout details = insetColumn(0, 0, 0);
        TextView heading = cardHeading(book.title(), true);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(heading);
        gap(details, 5);
        TextView metadata = label(summary, 12, MUTED, false);
        metadata.setMaxLines(2);
        metadata.setEllipsize(TextUtils.TruncateAt.END);
        details.addView(metadata);
        addTags(details, book);
        details.setOnClickListener(view -> card.performClick());
        details.setOnLongClickListener(view -> card.performLongClick());
        card.addView(details, weight());
        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
        gap(parent, 9);
        return card;
    }

    private void syncFavoriteCover(CoverThumbnail cover) {
        cover.setWanted(screen.equals("library") && cover.isAttachedToWindow()
                && cover.getGlobalVisibleRect(coverBounds) && coverBounds.height() > 0);
    }

    private final class CoverThumbnail extends FrameLayout {
        private final String id;
        private final int requestedWidth;
        private final boolean resume;
        private final ImageView picture;
        private ReaderRepository.Ticket request;
        private boolean wanted;

        CoverThumbnail(String id, int width, boolean resume) {
            super(MainActivity.this);
            this.id = id;
            this.requestedWidth = dp(width);
            this.resume = resume;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            if (resume) setVisibility(GONE);
            else {
                setBackground(shape(SURFACE_LOW, 8, STROKE));
                setClipToOutline(true);
                addView(icon(R.drawable.ic_library, VIOLET), new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            }
            picture = new ImageView(MainActivity.this);
            picture.setId(resume ? R.id.resume_cover : R.id.favorite_cover);
            picture.setTag(id);
            picture.setBackgroundColor(SURFACE_LOW);
            picture.setScaleType(resume ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
            picture.setVisibility(GONE);
            addView(picture, new FrameLayout.LayoutParams(-1, -1));
            if (resume) {
                View shade = new View(MainActivity.this);
                shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0xf0100e1c, 0xc0100e1c, 0x1a100e1c}));
                addView(shade, new FrameLayout.LayoutParams(-1, -1));
            }
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (resume) setWanted(true);
        }

        @Override protected void onDetachedFromWindow() {
            setWanted(false);
            super.onDetachedFromWindow();
        }

        void setWanted(boolean visible) {
            if (wanted == visible) return;
            wanted = visible;
            if (visible) {
                request = repo.coverThumbnail(id, requestedWidth, !resume && store.previews(), bitmap -> {
                    if (bitmap == null || !wanted || !isAttachedToWindow()) return;
                    picture.setImageBitmap(bitmap);
                    picture.setVisibility(VISIBLE);
                    setVisibility(VISIBLE);
                });
            } else {
                if (request != null) request.cancel();
                request = null;
                picture.setImageDrawable(null);
                picture.setVisibility(GONE);
                if (resume) setVisibility(GONE);
            }
        }
    }

    private void emptyShelf(LinearLayout column, String title, String summary) {
        LinearLayout content = insetColumn(16, 19, 19);
        content.setMinimumHeight(dp(100));
        content.addView(label(title, 19, INK, true));
        TextView hint = label(summary, 13, INK, false);
        hint.setMaxWidth(dp(Math.max(160, getResources().getConfiguration().screenWidthDp * 3 / 5)));
        gap(content, 7);
        content.addView(hint, new LinearLayout.LayoutParams(-2, -2));
        column.addView(lunarPanel(content));
        gap(column, 10);
        column.addView(button("去发现", false, () -> navigate(this::returnToDiscover)));
    }

    private void offlineChanged() {
        if (!screen.equals("library") || !libraryTab.equals("offline")) return;
        for (ReaderStore.Offline item : store.offline()) {
            String id = item.book().id();
            TextView label = offlineLabels.get(id);
            if (label == null) continue;
            String progress = offline.runningDetail(id);
            if (item.status() != ReaderStore.OfflineStatus.READY) label.setTag(null);
            switch (item.status()) {
                case QUEUED -> label.setText(progress.isEmpty() ? "等待下载 · 点此管理" : progress);
                case PAUSED -> label.setText("已暂停 · 点此继续");
                case FAILED -> label.setText("下载未完成 · 点此重试");
                case LOW_SPACE -> label.setText("存储空间不足 · 点此管理");
                case READY -> {
                    if (label.getTag() != null) continue;
                    Object check = new Object();
                    label.setTag(check);
                    label.setText("正在校验离线文件…");
                    cacheWork.execute(() -> {
                        ReaderRepository.OfflineState state = repo.inspectOffline(id);
                        ui.post(() -> {
                            if (!screen.equals("library") || offlineLabels.get(id) != label || label.getTag() != check) return;
                            ReaderStore.Offline current = offline.entry(id);
                            if (current == null || current.status() != ReaderStore.OfflineStatus.READY) return;
                            label.setText(state.complete() ? "可离线阅读 · " + state.total() + " 页"
                                    : "离线文件不完整 · 点此修复");
                        });
                    });
                }
            }
        }
    }

    private void offlineActions(ReaderStore.Book book) {
        ReaderStore.Offline entry = offline.entry(book.id());
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle("离线下载 · " + book.title())
                .setNegativeButton("关闭", null);
        if (entry == null) {
            dialog.setMessage("保存目录和正文，可断网阅读。应用回到前台后会继续未完成的任务。")
                    .setPositiveButton("下载离线版", (ignored, which) -> offline.set(book, ReaderStore.OfflineStatus.QUEUED));
        } else {
            boolean queued = entry.status() == ReaderStore.OfflineStatus.QUEUED;
            String action = queued ? "暂停" : entry.status() == ReaderStore.OfflineStatus.READY ? "校验并补齐" : "继续下载";
            dialog.setPositiveButton(action, (ignored, which) -> offline.set(book,
                    queued ? ReaderStore.OfflineStatus.PAUSED : ReaderStore.OfflineStatus.QUEUED));
            if (entry.status() == ReaderStore.OfflineStatus.LOW_SPACE) {
                dialog.setMessage("腾出存储空间后可以续传，已缓存内容会保留。")
                        .setNeutralButton("缓存管理", (ignored, which) -> openCacheManager());
            } else {
                dialog.setMessage("离线作品会保留，正文或目录可在缓存管理中清理。")
                        .setNeutralButton("移出离线书架", (ignored, which) -> {
                            offline.set(book, null);
                            if (screen.equals("library")) library();
                        });
            }
        }
        dialog.show();
    }

    private void settings() {
        reset("settings");
        LinearLayout column = panelScroll();
        column.addView(label("阅读设置", 30, INK, true));
        section(column, "显示与阅读");
        LinearLayout previews = row();
        previews.setPadding(dp(15), dp(12), dp(12), dp(12));
        previews.setBackground(shape(PANEL, 19, STROKE));
        LinearLayout previewText = insetColumn(0, 0, 0);
        previewText.addView(label("搜索首图", 16, INK, true));
        gap(previewText, 4);
        previewText.addView(label("在推荐与搜索结果中显示首图，也为可见收藏补载封面。", 12, MUTED, false));
        previews.addView(previewText, weight());
        Switch toggle = new Switch(this);
        toggle.setChecked(store.previews());
        toggle.setContentDescription("搜索首图");
        toggle.setOnCheckedChangeListener((view, checked) -> store.previews(checked));
        previews.addView(toggle);
        column.addView(previews);
        gap(column, 9);
        String[] grids = {"一行 1 个", "一行 2 个", "一行 3 个"};
        addCard(column, "展示图大小  ·  " + grids[store.columns() - 1], "调整发现页网格。阅读正文仍保持全宽。",
                () -> choose("展示图大小", grids, store.columns() - 1, selected -> {
                    if (store.columns() != selected + 1) searchOffset = 0;
                    store.columns(selected + 1); settings();
                }));
        String[] rows = {"仅当前可见", "再加载 1 行", "再加载 2 行", "再加载 3 行"};
        addCard(column, "展示图预加载  ·  " + rows[store.previewRows()], "控制可见区域以下提前加载多少行首图。",
                () -> choose("展示图预加载", rows, store.previewRows(), selected -> {
                    store.previewRows(selected); settings();
                }));
        addCard(column, "正文预加载  ·  " + READER_RANGE_LABELS[option(READER_RANGES, store.readerAhead())],
                "按页预加载或提前缓存全册。也可在阅读页临时缓存当前作品。",
                () -> choose("正文预加载", READER_RANGE_LABELS, option(READER_RANGES, store.readerAhead()), selected -> {
                    store.readerAhead(READER_RANGES[selected]); settings();
                }));
        section(column, "加载与存储");
        addCard(column, "加载并发  ·  " + store.workers(), "同时处理的搜索、详情和图片任务。移动网络建议 1–3。", () -> {
            String[] values = {"1", "2", "3", "4", "5", "6", "7", "8"};
            choose("最大并发数", values, store.workers() - 1, selected -> {
                store.workers(selected + 1); repo.setLimits(store.workers(), store.autoWorkers()); settings();
            });
        });
        addCard(column, "自动加载并发  ·  " + store.autoWorkers(), "限制后台预加载任务，不超过总并发。",
                () -> {
                    String[] values = new String[store.workers()];
                    for (int position = 0; position < values.length; position++) values[position] = Integer.toString(position + 1);
                    choose("自动加载并发上限", values, store.autoWorkers() - 1, selected -> {
                        store.autoWorkers(selected + 1); repo.setLimits(store.workers(), store.autoWorkers()); settings();
                    });
                });
        addCard(column, "缓存保留  ·  " + CACHE_DAY_LABELS[option(CACHE_DAYS, store.cacheDays())],
                "从文件最后一次使用起计时。过期文件在使用 App 时清理。",
                () -> choose("自动清理时限", CACHE_DAY_LABELS, option(CACHE_DAYS, store.cacheDays()), selected -> {
                    store.cacheDays(CACHE_DAYS[selected]); repo.cache.setDays(store.cacheDays());
                    sweepCache(true); settings();
                }));
        addCard(column, "缓存管理", "查看每部作品的缓存，按首图、目录或正文分别清理。", this::openCacheManager);
        section(column, "个性化推荐");
        addCard(column, "按阅读行为调整", store.learnRecommendations()
                        ? "已开启 · 根据打开与有效阅读调整权重" : "已关闭 · 根据收藏推荐",
                () -> choose("按阅读行为调整", new String[]{"开启", "关闭"}, store.learnRecommendations() ? 0 : 1, selected -> {
                    store.learnRecommendations(selected == 0);
                    personalDirty = true;
                    settings();
                }));
        addCard(column, "清除推荐行为", "重置本机的打开与有效阅读记录。",
                () -> confirm("清除推荐行为？", "清除后会从收藏重新建立推荐。",
                        () -> {
                            store.clearRecommendationActivity();
                            personalDirty = true;
                            toast("已清除推荐行为");
                        }));
        section(column, "开源信息");
        addCard(column, getString(R.string.about_title),
                getString(R.string.about_summary, getString(R.string.brand_full_name)), this::showLicense);
        nav("settings");
        restorePanelPosition();
    }

    private void nav(String current) {
        LinearLayout bar = row();
        bar.setPadding(dp(12), dp(4), dp(12), dp(5));
        bar.setBackgroundColor(SURFACE_LOW);
        String[] destinations = {"discover", "library", "settings"};
        String[] titles = {"发现", "书架", "设置"};
        int[] icons = {R.drawable.ic_discover, R.drawable.ic_library, R.drawable.ic_settings};
        int[] navigationIds = {R.id.nav_discover, R.id.nav_library, R.id.nav_settings};
        Runnable[] actions = {this::returnToDiscover, this::library, this::settings};
        for (int position = 0; position < titles.length; position++) {
            String destination = destinations[position];
            Runnable action = actions[position];
            boolean selected = current.equals(destination);
            LinearLayout item = insetColumn(0, 3, 2);
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(52));
            item.setId(navigationIds[position]);
            item.setContentDescription(titles[position]);
            item.setSelected(selected);
            item.setFocusable(true);
            item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(android.widget.Button.class.getName());
                }
            });
            item.setBackground(touch(Color.TRANSPARENT, 15, 0));
            FrameLayout iconPill = new FrameLayout(this);
            iconPill.setBackground(shape(selected ? SELECTED : Color.TRANSPARENT, 15, 0));
            iconPill.addView(icon(icons[position], selected ? VIOLET : MUTED),
                    new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            item.addView(iconPill, new LinearLayout.LayoutParams(dp(59), dp(29)));
            TextView text = label(titles[position], 12, selected ? INK : MUTED, selected);
            text.setGravity(Gravity.CENTER);
            text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            item.addView(text);
            item.setOnClickListener(view -> {
                if (!selected) { hideKeyboard(root); navigate(action); }
            });
            bar.addView(item, weight());
        }
        View rule = new View(this);
        rule.setBackgroundColor(0xff2b263a);
        root.addView(rule, new LinearLayout.LayoutParams(-1, dp(1)));
        root.addView(bar);
    }

    private boolean discoveryNeedsRefresh() {
        return (personalDirty && query.order().equals(ReaderStore.Query.PERSONAL)) || searchSession.shelfChanged(store);
    }

    private void returnToDiscover() {
        if (discoveryNeedsRefresh() && (results.isEmpty() || (searchPosition == 0 && searchOffset == 0))) {
            startQuery(query, false);
            return;
        }
        if (query.filters().hideRead() || query.filters().hideFavorites()) {
            Set<String> hidden = query.filters().hiddenIds(store);
            int removedAbove = 0;
            for (int index = 0; index < Math.min(searchPosition, results.size()); index++) {
                if (hidden.contains(results.get(index).id())) removedAbove++;
            }
            searchPosition -= removedAbove;
            results.removeIf(book -> hidden.contains(book.id()));
            resultIds.removeAll(hidden);
        }
        discover();
        if (results.isEmpty() && !searching && !searchFailed && next != 0) loadSearch(true);
    }

    private void showLicense() {
        StringBuilder text = new StringBuilder(getString(R.string.license_notice)).append("\n\n");
        try (BufferedReader input = new BufferedReader(new InputStreamReader(
                getAssets().open("LICENSE"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) text.append(line).append('\n');
        } catch (IOException missing) {
            text.append(getString(R.string.license_unavailable));
        }
        new AlertDialog.Builder(this).setTitle(R.string.license_title).setMessage(text)
                .setPositiveButton("关闭", null).show();
    }

    private void openCacheManager() {
        navigate(this::cacheManager);
    }

    private void cacheManager() {
        reset("cache");
        LinearLayout column = panelScroll();
        column.addView(button("‹  返回", false, this::onBackPressed));
        gap(column, 12);
        column.addView(label("缓存管理", 28, INK, true));
        gap(column, 8);
        TextView summary = label("正在读取缓存…", 13, MUTED, false);
        column.addView(summary);
        gap(column, 10);
        LinearLayout entries = insetColumn(0, 0, 0);
        List<BookCache.Entry> snapshot = new ArrayList<>();
        filterBox(column, "筛选缓存标题、标签或 JM ID", cacheFilter, value -> {
            cacheFilter = value;
            renderCache(entries, snapshot, cacheFilter);
        });
        gap(column, 12);
        column.addView(button("清理全部缓存", false, () -> confirm("清理全部作品缓存？",
                "将移除首图、目录和正文缓存，不影响收藏、历史或已保存的 PDF。", () -> clearCache(null, null))));
        gap(column, 10);
        column.addView(entries);
        cacheWork.execute(() -> {
            List<BookCache.Entry> loaded = repo.cache.list();
            long available = repo.storage.availableBytes();
            ui.post(() -> {
                if (isDestroyed() || !screen.equals("cache") || !column.isAttachedToWindow()) return;
                snapshot.addAll(loaded);
                long bytes = 0;
                for (BookCache.Entry item : loaded) bytes += item.total();
                summary.setText(loaded.size() + " 部作品  ·  " + Formatter.formatFileSize(this, bytes)
                        + "\n设备可用空间  " + Formatter.formatFileSize(this, available));
                renderCache(entries, snapshot, cacheFilter);
                restorePanelPosition();
            });
        });
    }

    private void renderCache(LinearLayout column, List<BookCache.Entry> entries, String text) {
        column.removeAllViews();
        LocalFilter filter = new LocalFilter(text);
        boolean found = false;
        for (BookCache.Entry entry : entries) {
            ReaderStore.Book book = entry.book();
            if (!matchesBook(filter, book)) continue;
            found = true;
            String summary = "JM " + book.id() + "  ·  " + Formatter.formatFileSize(this, entry.total())
                    + "  ·  正文 " + entry.count(BookCache.Kind.PAGES) + " 页";
            addCard(column, book.title(), summary, () -> cacheEntry(entry));
        }
        if (!found) addCard(column, text.trim().isEmpty() ? "暂无缓存" : "没有匹配缓存",
                "可从这里打开已缓存的作品，也可按类型清理。", null);
    }

    private void cacheEntry(BookCache.Entry entry) {
        String[] actions = new String[5];
        actions[0] = "打开作品";
        BookCache.Kind[] kinds = BookCache.Kind.values();
        for (int position = 0; position < kinds.length; position++) {
            actions[position + 1] = "清理" + CACHE_TYPES[position] + "  ·  "
                    + Formatter.formatFileSize(this, entry.bytes()[position]);
        }
        actions[4] = "清理此作品的全部缓存";
        new AlertDialog.Builder(this).setTitle(entry.book().title()).setItems(actions, (dialog, which) -> {
            if (which == 0) openBook(entry.book());
            else confirm(actions[which] + "？", "不会删除收藏、观看历史或已导出的 PDF。",
                    () -> clearCache(entry.book().id(), which == 4 ? null : kinds[which - 1]));
        }).setNegativeButton("取消", null).show();
    }

    private void clearCache(String id, BookCache.Kind kind) {
        if (pdf.busy()) { toast("请等 PDF 导出完成后再清理"); return; }
        if (cacheChanging) return;
        cacheChanging = true;
        offline.beforeClear(id, kind);
        cacheWork.execute(() -> {
            store.flushOffline();
            repo.cache.clear(id, kind);
            if (id == null && kind == null) repo.resultCache.clear();
            repo.bitmaps.clear();
            ui.post(() -> {
                cacheChanging = false;
                offline.release();
                if (!isDestroyed() && screen.equals("cache")) cacheManager();
            });
        });
    }

    private void openBook(ReaderStore.Book book) {
        rememberInteraction(book, ReaderStore.Interaction.OPEN);
        navigate(() -> openBook(book, false));
    }

    private void openBook(ReaderStore.Book book, boolean refresh) {
        ui.removeCallbacks(trackReading);
        readerFooterOffset = null;
        visibleReadingMillis = 0;
        if (!screen.isEmpty() && !screen.equals("reader")) returnScreen = screen;
        if (albumJob != null) albumJob.cancel();
        cancelRelated();
        preload.forEach(ReaderRepository.Ticket::cancel);
        preload.clear();
        offlinePages.values().forEach(ReaderRepository.Ticket::cancel);
        offlinePages.clear();
        queuedPages.clear();
        preloadNext = 0;
        preloadLowSpace = false;
        album = null;
        hideKeyboard(root);
        repo.noteBook(book);
        preloadWhole = store.readerAhead() < 0;
        loadedPages = 0; failedPages = 0;
        opening = book;
        received.clear(); missing.clear(); retrying.clear();
        chapterCursor = 0; chaptersReady = 0;
        plan = null; incoming = null;
        resumeAt = store.progress(book.id());
        reset("reader");
        LinearLayout column = panelScroll();
        column.addView(button("‹  返回", false, this::exitReader));
        gap(column, 18);
        column.addView(label("JM " + book.id(), 12, VIOLET, true));
        column.addView(label(book.title(), 25, INK, true));
        gap(column, 14);
        openingStatus = label("正在获取全册目录…", 15, MUTED, false);
        column.addView(openingStatus);
        albumJob = repo.albumIndex(book.id(), refresh, (value, error) -> {
            if (!screen.equals("reader") || opening != book) return;
            if (error != null || value.parts().isEmpty()) { retryBook(book, error); return; }
            personalDirty |= store.refreshFavorite(value.book());
            rememberInteraction(value.book(), ReaderStore.Interaction.METADATA);
            plan = value;
            incoming = new ReaderRepository.Album(value.book(), value.author(), new ArrayList<>(), new ArrayList<>());
            openingStatus.setText("正在打开首章，后续章节将继续加载…");
            int saved = resumeAt == null ? -1 : plan.parts().indexOf(resumeAt.chapterId());
            for (int index = 0; index < plan.parts().size(); index++) loadChapter(index, index == 0 || index == saved ? 3 : 12);
        });
    }

    private void retryBook(ReaderStore.Book book) {
        retryBook(book, null);
    }

    private void retryBook(ReaderStore.Book book, Exception error) {
        String hint = networkHint(error);
        openingStatus.setText((hint.isEmpty() ? "来源未返回可阅读的正文" : hint) + " · 点此重新获取");
        openingStatus.setTextColor(GREEN);
        openingStatus.setOnClickListener(view -> openBook(book, true));
    }

    private void loadChapter(int index, int priority) {
        ReaderRepository.Plan source = plan;
        preload.add(repo.chapter(source.book().id(), source.parts().get(index), priority,
                (chapter, error) -> {
                    if (plan != source) return;
                    retrying.remove(index);
                    boolean insert = false;
                    if (error != null || chapter.pages().isEmpty()) missing.add(index);
                    else {
                        insert = missing.remove(index) && index < chapterCursor;
                        chaptersReady++;
                        received.put(index, chapter);
                    }
                    appendChapters(insert);
                    if (album != null) updatePreload();
                    else if (chapterCursor == plan.parts().size() && retrying.isEmpty()) retryBook(source.book());
                }));
    }

    private void retryChapters() {
        if (plan == null || missing.isEmpty()) return;
        for (int index : missing) retryChapter(index);
        if (album != null) updatePreload();
        else openingStatus.setText("正在重试章节…");
    }

    private void retryChapter(int index) {
        if (retrying.add(index)) loadChapter(index, 3);
    }

    private void appendChapters(boolean insert) {
        ReaderRepository.Album value = incoming;
        int before = value.pages().size();
        ReaderStore.Progress anchor = null;
        if (insert) {
            anchor = currentProgress();
            if (anchor == null && album != null) anchor = store.progress(album.book().id());
            value.pages().clear();
            value.chapters().clear();
            chapterCursor = 0;
        }
        while (chapterCursor < plan.parts().size()) {
            ReaderRepository.ChapterPages chunk = received.get(chapterCursor);
            if (chunk == null && !missing.contains(chapterCursor)) break;
            int index = chapterCursor++;
            if (chunk == null) continue;
            value.chapters().add(new ReaderRepository.Chapter(index, chunk.title(), value.pages().size()));
            for (ReaderRepository.Page page : chunk.pages()) value.pages().add(ReaderRepository.readerPage(index, page));
        }
        int total = value.pages().size();
        if (total == 0) return;
        if (album == null) showReader(value);
        else if (insert) strip.replaced();
        else if (total > before) strip.appended(before, total - before);
        if (chapterCursor == plan.parts().size()) strip.setFooter(relatedFooter);
        if (resumeAt != null && restoreProgress(resumeAt)) resumeAt = null;
        else if (anchor != null) restoreProgress(anchor);
        restoreReaderFooter();
        if (store.progress(value.book().id()) == null) store.remember(new ReaderStore.Progress(value.book(), 0, total, 0));
        if (insert) preloadNext = 0;
        queueOfflinePages();
    }

    private boolean restoreProgress(ReaderStore.Progress progress) {
        int position = -1;
        if (progress.chapterId().isEmpty()) {
            if (progress.page() < album.pages().size() || (missing.isEmpty() && chapterCursor == plan.parts().size())) {
                position = Math.max(0, Math.min(progress.page(), album.pages().size() - 1));
            }
        } else {
            int index = plan.parts().indexOf(progress.chapterId());
            for (ReaderRepository.Chapter chapter : album.chapters()) {
                if (chapter.index() != index) continue;
                int pages = received.get(index).pages().size();
                position = chapter.start() + Math.max(0, Math.min(progress.chapterPage(), pages - 1));
                break;
            }
            if (index < 0 && chapterCursor == plan.parts().size() && missing.isEmpty()) {
                position = Math.max(0, Math.min(progress.page(), album.pages().size() - 1));
            }
        }
        if (position < 0) return false;
        if (progress.fraction() >= 0) strip.jumpFraction(position, progress.fraction());
        else strip.jump(position, Math.min(0, progress.offset()));
        return true;
    }

    private void queueOfflinePages() {
        ReaderRepository.Album value = album;
        while (preloadWhole && !preloadLowSpace && offlinePages.size() < 4 && preloadNext < value.pages().size()) {
            ReaderRepository.Media media = value.pages().get(preloadNext++).media();
            if (!queuedPages.add(media.key())) continue;
            offlinePages.put(media.key(), repo.image(media, 22, (file, error) -> {
                if (album != value) return;
                offlinePages.remove(media.key());
                if (StorageSpace.isFull(error)) {
                    preloadLowSpace = true;
                    offlinePages.values().forEach(ReaderRepository.Ticket::cancel);
                    offlinePages.clear();
                    updatePreload();
                    return;
                }
                if (error == null) loadedPages++; else failedPages++;
                updatePreload();
                queueOfflinePages();
            }));
        }
    }

    private void showReader(ReaderRepository.Album value) {
        reset("reader");
        album = value;
        readerChrome = true;
        readerBar = row();
        readerBar.setPadding(dp(10), dp(7), dp(10), dp(7));
        readerBar.setBackgroundColor(SURFACE_LOW);
        TextView back = button("‹", false, this::exitReader);
        back.setContentDescription("返回");
        readerBar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        space(readerBar, 9);
        TextView title = label(album.book().title(), 15, INK, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setOnClickListener(view -> bookInfo());
        readerBar.addView(title, weight());
        TextView favorite = button(store.favorite(album.book().id()) ? "★" : "☆", false, () -> {});
        favorite.setContentDescription("切换收藏");
        favorite.setOnClickListener(view -> {
            store.toggle(album.book());
            personalDirty = true;
            boolean added = store.favorite(album.book().id());
            favorite.setText(added ? "★" : "☆");
            toast(added ? "已收藏" : "已移出收藏");
        });
        readerBar.addView(favorite, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView offlineButton = button("离线", false, () -> offlineActions(value.book()));
        offlineButton.setContentDescription("离线下载与管理");
        space(readerBar, 4);
        readerBar.addView(offlineButton, new LinearLayout.LayoutParams(dp(64), dp(48)));
        root.addView(readerBar);
        readerMetadata = insetColumn(14, 0, 6);
        readerMetadata.setBackgroundColor(SURFACE_LOW);
        String metadata = metadataLine(value.book());
        String chaptersInfo = plan.parts().size() + " 章  ·  JM " + value.book().id();
        TextView info = label(metadata.isEmpty() ? chaptersInfo : metadata + "  ·  " + chaptersInfo, 12, MUTED, false);
        info.setMaxLines(1);
        info.setEllipsize(TextUtils.TruncateAt.END);
        readerMetadata.addView(info);
        readerMetadata.setOnClickListener(view -> bookInfo());
        addTags(readerMetadata, value.book());
        root.addView(readerMetadata);

        strip = new PageStrip(this, repo, decoder, new PageStrip.Source() {
            @Override public int size() { return value.pages().size(); }
            @Override public PageStrip.Tile tile(int position) {
                return new PageStrip.Tile("", "", "第 " + (position + 1) + " 页", value.pages().get(position).media());
            }
        }, false, true, 1, store.readerAhead() < 0 ? 2 : store.readerAhead(), position -> toggleChrome(), this::readerWindow);
        root.addView(strip, flexible());
        readerControls = insetColumn(12, 7, 7);
        readerControls.setBackgroundColor(SURFACE_LOW);
        readerProgress = progressLine();
        readerProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        readerControls.addView(readerProgress, new LinearLayout.LayoutParams(-1, dp(3)));
        gap(readerControls, 4);
        preloadStatus = label("正在准备全册…", 11, MUTED, false);
        preloadStatus.setGravity(Gravity.CENTER);
        preloadStatus.setOnClickListener(view -> readerCacheActions());
        readerControls.addView(preloadStatus);
        LinearLayout actions = row();
        readingPosition = button("页码", false, this::jumpDialog);
        actions.addView(readingPosition, weight());
        space(actions, 6);
        actions.addView(button("目录", false, this::chapters), weight());
        space(actions, 6);
        exportButton = button("保存 PDF", false, this::exportPdf);
        exportButton.setTextColor(VIOLET);
        exportButton.setBackground(touch(SELECTED, 15, 0));
        actions.addView(exportButton, weight());
        readerControls.addView(actions);
        root.addView(readerControls);
        readingPosition.setText("1 / " + value.pages().size());
        updatePreload();
        exportChanged();
        prepareRelated();
        startReadingTimer();
    }

    private boolean rememberInteraction(ReaderStore.Book book, ReaderStore.Interaction interaction) {
        boolean changed = store.rememberInteraction(book, interaction, System.currentTimeMillis());
        personalDirty |= changed;
        return changed;
    }

    private final Runnable trackReading = new Runnable() {
        @Override public void run() {
            if (!readerResumed || album == null || strip == null || !store.learnRecommendations()) return;
            if (hasWindowFocus() && strip.hasVisiblePage()
                    && strip.getScrollState() != PageStrip.SCROLL_STATE_SETTLING) visibleReadingMillis += 2_000;
            if (visibleReadingMillis < 16_000) {
                ui.postDelayed(this, 2_000);
            } else if (rememberInteraction(album.book(), ReaderStore.Interaction.READ)
                    && relatedJob == null && !relatedBooks.isEmpty() && strip.last() < album.pages().size()) {
                loadRelated(true);
            }
        }
    };

    private void startReadingTimer() {
        ui.removeCallbacks(trackReading);
        if (readerResumed && album != null && store.learnRecommendations() && visibleReadingMillis < 16_000) {
            ui.postDelayed(trackReading, 2_000);
        }
    }

    private void readerWindow() {
        if (album == null || strip == null || strip.first() < 0 || !screen.equals("reader")) return;
        if (strip.consumeDrag()) resumeAt = null;
        int page = Math.min(strip.first() + 1, album.pages().size());
        readingPosition.setText(page + " / " + album.pages().size());
        readerProgress.setMax(album.pages().size());
        readerProgress.setProgress(page);
        ui.removeCallbacks(saveProgress);
        ui.postDelayed(saveProgress, 350);
    }

    private final Runnable saveProgress = () -> {
        if (resumeAt != null) return;
        ReaderStore.Progress progress = currentProgress();
        if (progress != null) store.remember(progress);
    };

    private ReaderStore.Progress currentProgress() {
        if (album == null || strip == null || strip.first() < 0 || strip.restoringAnchor() || !screen.equals("reader")) return null;
        int page = Math.min(strip.first(), album.pages().size() - 1);
        ReaderRepository.Page value = album.pages().get(page);
        return new ReaderStore.Progress(album.book(), page, album.pages().size(), page == strip.first() ? strip.offset() : 0,
                value.chapterId(), value.inChapter(), page == strip.first() ? strip.pageFraction() : .999f);
    }

    private void prepareRelated() {
        relatedFooter = insetColumn(18, 20, 20);
        relatedFooter.setBackgroundColor(BG);
        relatedFooter.addView(label("相似作品", 22, INK, true));
        gap(relatedFooter, 10);
        relatedPanel = insetColumn(0, 0, 0);
        relatedFooter.addView(relatedPanel);
        loadRelated();
    }

    private void loadRelated() {
        loadRelated(false);
    }

    private void loadRelated(boolean refresh) {
        ReaderRepository.Album current = album;
        LinearLayout panel = relatedPanel;
        TextView status = label("正在查找相似作品…", 13, MUTED, false);
        if (!refresh) {
            panel.removeAllViews();
            panel.addView(status);
        }
        String activity = store.recommendationActivity();
        relatedJob = repo.related(current.book(), activity, (page, error) -> {
            if (album != current || relatedPanel != panel) return;
            relatedJob = null;
            if (refresh && (error != null || page.items().isEmpty() || relatedBooks.equals(page.items())
                    || strip == null || strip.last() >= current.pages().size())) {
                restoreReaderFooter();
                return;
            }
            if (error != null) {
                status.setText("相似作品加载失败 · 点此重试");
                status.setOnClickListener(view -> loadRelated());
            } else if (page.items().isEmpty()) status.setText("暂未找到相似作品");
            else {
                relatedImages.forEach(ReaderRepository.Ticket::cancel);
                relatedImages.clear();
                panel.removeAllViews();
                relatedBooks = page.items();
                addRelatedCards(current, panel, page.items());
                if (!refresh && strip.last() < current.pages().size() && !activity.equals(store.recommendationActivity())) {
                    loadRelated(true);
                }
            }
            restoreReaderFooter();
        });
    }

    private void addRelatedCards(ReaderRepository.Album current, LinearLayout panel, List<ReaderStore.Book> books) {
        for (int index = 0; index < books.size(); index += 2) {
            LinearLayout row = row();
            row.setGravity(Gravity.TOP);
            row.addView(relatedCard(current, books.get(index)), weight());
            space(row, 8);
            if (index + 1 < books.size()) row.addView(relatedCard(current, books.get(index + 1)), weight());
            else row.addView(new View(this), weight());
            panel.addView(row);
            gap(panel, 8);
        }
    }

    private View relatedCard(ReaderRepository.Album current, ReaderStore.Book book) {
        LinearLayout card = insetColumn(8, 8, 8);
        card.setBackground(touch(PANEL, 14, STROKE));
        ImageView artwork = new ImageView(this);
        artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
        artwork.setBackgroundColor(BG);
        artwork.setContentDescription("首图 · JM " + book.id());
        card.addView(artwork, new LinearLayout.LayoutParams(-1, dp(152)));
        gap(card, 6);
        TextView title = label(book.title(), 14, INK, true);
        title.setMaxLines(2);
        title.setMinLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(title);
        String detail = metadataLine(book);
        TextView meta = label(detail.isEmpty() ? "JM " + book.id() : detail, 11, MUTED, false);
        meta.setMaxLines(1);
        meta.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(meta);
        addTags(card, book);
        card.setOnClickListener(view -> openBook(book));
        ReaderRepository.Media media = ReaderRepository.Media.preview(book.id());
        PageBitmaps.Key key = PageBitmaps.key(media, Math.min(dp(170), getResources().getDisplayMetrics().widthPixels / 2), 720);
        Bitmap instant = repo.bitmaps.get(key);
        if (instant != null) artwork.setImageBitmap(instant);
        else relatedImages.add(repo.image(media, 16, (file, error) -> {
            if (album != current || error != null) return;
            try {
                decoder.execute(() -> {
                    Bitmap bitmap = repo.bitmaps.decode(key, file);
                    ui.post(() -> { if (album == current && !isDestroyed() && bitmap != null) artwork.setImageBitmap(bitmap); });
                });
            } catch (java.util.concurrent.RejectedExecutionException ignored) {}
        }));
        return card;
    }

    private void cancelRelated() {
        if (relatedJob != null) relatedJob.cancel();
        relatedJob = null;
        relatedBooks = java.util.Collections.emptyList();
        relatedImages.forEach(ReaderRepository.Ticket::cancel);
        relatedImages.clear();
        relatedPanel = null;
        relatedFooter = null;
    }

    private void updatePreload() {
        int total = album.pages().size();
        readerProgress.setVisibility(missing.isEmpty() && chapterCursor == plan.parts().size() ? View.VISIBLE : View.INVISIBLE);
        if (preloadLowSpace) preloadStatus.setText("存储空间不足 · 全册缓存已暂停");
        else if (!retrying.isEmpty()) preloadStatus.setText("正在重试 " + retrying.size() + " 章…");
        else if (!missing.isEmpty()) preloadStatus.setText(missing.size() + " 章加载失败 · 可继续阅读，点此重试");
        else if (chapterCursor < plan.parts().size()) preloadStatus.setText("章节加载中 · " + chaptersReady + " / " + plan.parts().size());
        else if (!preloadWhole) preloadStatus.setText("目录已就绪 · 点此缓存全册");
        else if (total > 0 && loadedPages == total) preloadStatus.setText("全册已缓存 · 点击漫画可隐藏工具栏");
        else if (loadedPages + failedPages == total) preloadStatus.setText("已缓存 " + loadedPages + " / " + total
                + " 页 · " + failedPages + " 页失败，点此重试");
        else preloadStatus.setText("全册加载中  ·  " + loadedPages + " / " + total + " 页");
    }

    private void readerCacheActions() {
        if (preloadLowSpace) {
            new AlertDialog.Builder(this).setTitle("存储空间不足")
                    .setMessage("已缓存的内容会保留。腾出空间后可以继续缓存全册。")
                    .setNegativeButton("缓存管理", (dialog, which) -> openCacheManager())
                    .setPositiveButton("继续缓存", (dialog, which) -> restartPreload()).show();
            return;
        }
        if (!missing.isEmpty()) { retryChapters(); return; }
        if (!preloadWhole || (failedPages > 0 && loadedPages + failedPages == album.pages().size())) {
            restartPreload();
        } else if (loadedPages < album.pages().size()) {
            confirm("停止全册预加载？", "已缓存的内容会保留，仍可继续阅读。", () -> {
                offlinePages.values().forEach(ReaderRepository.Ticket::cancel);
                offlinePages.clear();
                preloadWhole = false;
                updatePreload();
            });
        }
    }

    private void restartPreload() {
        preloadWhole = true;
        preloadLowSpace = false;
        queuedPages.clear();
        preloadNext = 0;
        loadedPages = 0;
        failedPages = 0;
        queueOfflinePages();
        updatePreload();
    }

    private void toggleChrome() {
        readerChrome = !readerChrome;
        readerBar.setVisibility(readerChrome ? View.VISIBLE : View.GONE);
        readerMetadata.setVisibility(readerChrome ? View.VISIBLE : View.GONE);
        readerControls.setVisibility(readerChrome ? View.VISIBLE : View.GONE);
    }

    private void jumpDialog() {
        EditText page = new EditText(this);
        page.setInputType(InputType.TYPE_CLASS_NUMBER);
        page.setHint("1–" + album.pages().size());
        new AlertDialog.Builder(this).setTitle("跳转到页码").setView(page).setNegativeButton("取消", null)
                .setPositiveButton("跳转", (dialog, which) -> {
                    try {
                        int number = Integer.parseInt(page.getText().toString());
                        if (number < 1 || number > album.pages().size()) { toast("页码超出范围"); return; }
                        resumeAt = null;
                        strip.jump(number - 1, 0);
                    } catch (NumberFormatException error) { toast("请输入有效页码"); }
                }).show();
    }

    private void chapters() {
        ReaderRepository.Chapter[] available = new ReaderRepository.Chapter[plan.parts().size()];
        for (ReaderRepository.Chapter chapter : album.chapters()) available[chapter.index()] = chapter;
        String[] titles = new String[available.length];
        for (int index = 0; index < titles.length; index++) {
            ReaderRepository.Chapter chapter = available[index];
            titles[index] = chapter == null ? "第 " + (index + 1) + " 章 · "
                    + (missing.contains(index) && !retrying.contains(index) ? "加载失败，点此重试" : "加载中…")
                    : chapter.title() + "  ·  第 " + (chapter.start() + 1) + " 页";
        }
        new AlertDialog.Builder(this).setTitle("全册目录").setItems(titles,
                (dialog, which) -> {
                    for (ReaderRepository.Chapter chapter : album.chapters()) {
                        if (chapter.index() != which) continue;
                        resumeAt = null;
                        strip.jump(chapter.start(), 0);
                        return;
                    }
                    if (missing.contains(which)) { retryChapter(which); updatePreload(); }
                }).setNegativeButton("关闭", null).show();
    }

    private void bookInfo() {
        ReaderStore.Book book = album.book();
        List<String> terms = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (String author : book.author().split("、")) {
            if (author.isEmpty()) continue;
            terms.add(author);
            labels.add("作者 · " + author);
        }
        int authors = terms.size();
        for (String tag : book.tags()) { terms.add(tag); labels.add("标签 · " + tag); }
        AlertDialog.Builder details = new AlertDialog.Builder(this)
                .setTitle(book.title() + "\nJM " + book.id() + "  ·  " + album.pages().size() + " 页")
                .setNegativeButton("关闭", null);
        if (terms.isEmpty()) details.setMessage("暂无可搜索的作者或标签");
        else details.setItems(labels.toArray(new String[0]), (dialog, which) ->
                searchMetadata(terms.get(which), which < authors ? "author" : "tag"));
        details.show();
    }

    private void searchTag(String tag) { searchMetadata(tag, "tag"); }

    private void searchMetadata(String term, String scope) {
        openSearch(new ReaderStore.Query(term, scope, "tf", "a"));
    }

    private void openSearch(ReaderStore.Query value) {
        navigate(() -> startQuery(value));
    }

    private void navigate(Runnable target) {
        Runnable origin = switch (screen) {
            case "discover" -> discoveryReturn();
            case "library" -> {
                String tab = libraryTab;
                String filter = libraryFilters.getOrDefault(tab, "");
                SearchFilters advanced = shelfFilters.getOrDefault(tab, SearchFilters.NONE);
                yield () -> {
                    libraryTab = tab;
                    libraryFilters.put(tab, filter);
                    shelfFilters.put(tab, advanced);
                    library();
                };
            }
            case "settings" -> this::settings;
            case "cache" -> {
                String filter = cacheFilter;
                yield () -> { cacheFilter = filter; cacheManager(); };
            }
            case "reader" -> readerReturn();
            default -> null;
        };
        if (origin != null) {
            String key = activePanelKey;
            int position = activePanel == null ? 0 : activePanel.getScrollY();
            backStack.push(() -> {
                if (key != null) panelOffsets.put(key, position);
                origin.run();
            });
            if (backStack.size() > 24) backStack.removeLast();
        }
        if (screen.equals("reader")) leaveReader();
        target.run();
    }

    private Runnable discoveryReturn() {
        ReaderStore.Query savedQuery = query;
        SearchSession savedSession = searchSession;
        SearchSession savedPagination = savedSession.snapshot();
        List<ReaderStore.Book> savedResults = new ArrayList<>(results);
        ReaderRepository.SearchPage savedRefresh = pendingRefresh;
        String savedDraft = draft;
        int savedMode = mode, savedOrder = order, savedPeriod = period;
        int savedNext = next, savedRequest = lastRequest;
        boolean savedFailed = searchFailed, savedFallback = personalFallback;
        String savedFailure = searchFailureHint;
        int position = strip != null && strip.first() >= 0 ? strip.first() : searchPosition;
        int offset = strip != null && strip.first() >= 0 ? strip.offset() : searchOffset;
        return () -> {
            if (searchSession != savedSession) {
                if (searchJob != null) searchJob.cancel();
                query = savedQuery;
                searchSession = savedPagination;
                results.clear();
                results.addAll(savedResults);
                resultIds.clear();
                for (ReaderStore.Book book : results) resultIds.add(book.id());
                pendingRefresh = savedRefresh;
                next = savedNext;
                lastRequest = savedRequest;
                searchFailed = savedFailed;
                searchFailureHint = savedFailure;
                personalFallback = savedFallback;
                searching = false;
                showingSnapshot = false;
            }
            draft = savedDraft;
            mode = savedMode;
            order = savedOrder;
            period = savedPeriod;
            searchPosition = position;
            searchOffset = offset;
            returnToDiscover();
        };
    }

    private Runnable readerReturn() {
        ReaderStore.Book book = opening;
        if (book == null) return null;
        Integer offset = album != null && strip != null && strip.first() >= album.pages().size()
                ? strip.offset() : null;
        return () -> {
            openBook(book, false);
            readerFooterOffset = offset;
        };
    }

    private void restoreReaderFooter() {
        if (readerFooterOffset == null || strip == null || relatedJob != null || chapterCursor != plan.parts().size()) return;
        strip.jump(album.pages().size(), readerFooterOffset);
        readerFooterOffset = null;
    }

    private boolean goBack() {
        Runnable target = backStack.poll();
        if (target == null) return false;
        if (screen.equals("reader")) leaveReader();
        target.run();
        return true;
    }

    private void exitReader() {
        if (goBack()) return;
        leaveReader();
        if (returnScreen.equals("library")) library();
        else if (returnScreen.equals("cache")) cacheManager();
        else returnToDiscover();
    }

    private void leaveReader() {
        saveProgress.run();
        ui.removeCallbacks(trackReading);
        if (albumJob != null) albumJob.cancel();
        cancelRelated();
        preload.forEach(ReaderRepository.Ticket::cancel);
        preload.clear();
        offlinePages.values().forEach(ReaderRepository.Ticket::cancel);
        offlinePages.clear();
        album = null;
        plan = null;
        incoming = null;
        received.clear(); missing.clear(); retrying.clear();
        opening = null;
    }

    private void exportPdf() {
        if (album == null) return;
        boolean own = pdf.belongsTo(album.book().id());
        if (pdf.ready()) {
            if (own) {
                selectPdfDestination();
            } else {
                new AlertDialog.Builder(this).setTitle("上一份 PDF 等待保存").setMessage(pdf.filename())
                        .setNeutralButton("保存上一份", (dialog, which) -> selectPdfDestination())
                        .setNegativeButton("取消", null)
                        .setPositiveButton("生成当前作品", (dialog, which) -> {
                            if (pdfPreflight()) { pdf.discardReady(); pdf.start(album); }
                        }).show();
            }
            return;
        }
        if (pdf.busy()) { toast(own ? pdf.status() : "正在处理 " + pdf.filename()); return; }
        if (pdfPreflight()) pdf.start(album);
    }

    private boolean pdfPreflight() {
        if (album == null) return false;
        if (plan == null || !missing.isEmpty() || chapterCursor < plan.parts().size()) {
            toast(missing.isEmpty() ? "请等待全册目录加载完成" : "请先重试加载失败的章节");
            return false;
        }
        return true;
    }

    private void exportChanged() {
        boolean own = album != null && pdf.belongsTo(album.book().id());
        if (exportButton != null && screen.equals("reader")) {
            if (pdf.ready()) exportButton.setText(own ? "选择位置" : "上次 PDF");
            else exportButton.setText(pdf.busy() ? (own ? pdf.status() : "PDF 进行中") : "保存 PDF");
        }
        if (own && pdf.ready() && screen.equals("reader") && hasWindowFocus() && !pdf.asked()) selectPdfDestination();
    }

    private void selectPdfDestination() {
        if (!pdf.ready() || pdf.picking()) return;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/pdf").putExtra(Intent.EXTRA_TITLE, pdf.filename());
        pdf.beginPicker();
        try { startActivityForResult(intent, SAVE_PDF); }
        catch (android.content.ActivityNotFoundException missing) { pdf.endPicker(null); toast("系统缺少文件选择器"); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SAVE_PDF) pdf.endPicker(result == RESULT_OK && data != null ? data.getData() : null);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && pdf != null && !isDestroyed()) exportChanged();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        pdf.save(state);
        if (screen.equals("reader") && opening != null) {
            saveProgress.run();
            try {
                state.putString("reader.book", opening.json().toString());
                state.putString("reader.return", returnScreen);
            } catch (org.json.JSONException ignored) {}
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        ReaderStore.Progress anchor = currentProgress();
        super.onConfigurationChanged(config);
        if (anchor != null) restoreProgress(anchor);
        if (screen.equals("discover") && (config.screenWidthDp != discoveryWidth || config.screenHeightDp != discoveryHeight)) {
            discover();
        }
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (repo != null && level >= TRIM_MEMORY_RUNNING_LOW && level < TRIM_MEMORY_UI_HIDDEN) repo.bitmaps.clear();
    }
    @Override protected void onResume() {
        super.onResume();
        readerResumed = true;
        startReadingTimer();
        repo.pauseBackground(false);
        offline.active(store.accepted() && store.noticeAccepted());
        sweepCache(false);
    }

    @Override protected void onPause() {
        readerResumed = false;
        ui.removeCallbacks(trackReading);
        saveProgress.run();
        repo.pauseBackground(true);
        offline.active(false);
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (goBack()) return;
        if (screen.equals("reader")) exitReader();
        else if (screen.equals("cache")) settings();
        else if (screen.equals("library") || screen.equals("settings")) returnToDiscover();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (strip != null) strip.dispose();
        offline.close();
        pdf.close();
        repo.close();
        decoder.shutdown();
        exports.shutdown();
        cacheWork.shutdown();
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void sweepCache(boolean changed) {
        long now = System.currentTimeMillis();
        if ((!changed && now - lastSweep < 86_400_000L) || screen.equals("reader") || pdf.busy()) return;
        lastSweep = now;
        cacheWork.execute(repo.cache::prune);
    }

    private void reset(String target) {
        if (activePanel != null && activePanelKey != null) panelOffsets.put(activePanelKey, activePanel.getScrollY());
        activePanel = null;
        activePanelKey = null;
        screen = target;
        favoriteCovers.clear();
        if (strip != null) { strip.dispose(); strip = null; }
        repo.keepListSlot(target.equals("discover"));
        exportButton = null;
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        root.setBackgroundColor(BG);
        frame.removeAllViews();
        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        root.requestFocus();
    }

    private LinearLayout panelScroll() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout column = insetColumn(20, 20, 20);
        scroll.addView(column, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, flexible());
        activePanel = scroll;
        activePanelKey = screen.equals("library") ? "library:" + libraryTab : screen;
        return column;
    }

    private void restorePanelPosition() {
        ScrollView panel = activePanel;
        int position = panelOffsets.getOrDefault(activePanelKey, 0);
        if (panel == null || position <= 0) return;
        panel.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                panel.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (activePanel == panel) panel.scrollTo(0, position);
            }
        });
    }

    private LinearLayout addCard(LinearLayout parent, String title, String summary, Runnable action) {
        LinearLayout card = insetColumn(15, 12, 12);
        card.setBackground(action == null ? shape(PANEL, 19, STROKE) : touch(PANEL, 19, STROKE));
        card.addView(cardHeading(title, action != null));
        gap(card, 5);
        card.addView(label(summary, 12, MUTED, false));
        if (action != null) {
            card.setFocusable(true);
            card.setOnClickListener(view -> action.run());
        }
        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
        gap(parent, 9);
        return card;
    }

    private TextView cardHeading(String title, boolean actionable) {
        TextView heading = label(title, 16, INK, true);
        if (actionable) {
            android.graphics.drawable.Drawable chevron = getDrawable(R.drawable.ic_chevron).mutate();
            chevron.setTint(MUTED);
            heading.setCompoundDrawablePadding(dp(8));
            heading.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron, null);
        }
        return heading;
    }

    private void section(LinearLayout parent, String value) {
        gap(parent, 16);
        parent.addView(label(value, 13, VIOLET, true));
        gap(parent, 9);
    }

    private ImageView icon(int drawable, int tint) {
        ImageView image = new ImageView(this);
        image.setImageResource(drawable);
        image.setImageTintList(ColorStateList.valueOf(tint));
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private FrameLayout lunarPanel(LinearLayout content) {
        return lunarPanel(content, null);
    }

    private FrameLayout lunarPanel(LinearLayout content, View backgroundCover) {
        FrameLayout panel = new FrameLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                measureChild(content, width, height);
                int contentHeight = resolveSize(content.getMeasuredHeight(), height);
                super.onMeasure(width, MeasureSpec.makeMeasureSpec(contentHeight, MeasureSpec.EXACTLY));
            }
        };
        panel.setBackground(shape(SURFACE_LOW, 22, 0));
        panel.setClipToOutline(true);
        ImageView image = new ImageView(this) {
            @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
                super.onSizeChanged(width, height, oldWidth, oldHeight);
                int artworkWidth = getDrawable().getIntrinsicWidth();
                int artworkHeight = getDrawable().getIntrinsicHeight();
                float scale = Math.max((float) width / artworkWidth, (float) height / artworkHeight);
                android.graphics.Matrix position = new android.graphics.Matrix();
                position.setScale(scale, scale);
                position.postTranslate(width - artworkWidth * scale, (height - artworkHeight * scale) / 2);
                setImageMatrix(position);
            }
        };
        image.setImageResource(R.drawable.tpc_moon_tide);
        image.setScaleType(ImageView.ScaleType.MATRIX);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(image, new FrameLayout.LayoutParams(-1, -1));
        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xb0100e1c, 0x78131021, 0x00131021}));
        panel.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        if (backgroundCover != null) panel.addView(backgroundCover, new FrameLayout.LayoutParams(-1, -1));
        panel.addView(content, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL));
        return panel;
    }

    private android.widget.ProgressBar progressLine() {
        android.widget.ProgressBar line = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        line.setProgressTintList(ColorStateList.valueOf(VIOLET));
        line.setProgressBackgroundTintList(ColorStateList.valueOf(STROKE));
        return line;
    }

    private void filterBox(LinearLayout parent, String hint, String initial, Consumer<String> change) {
        LinearLayout controls = row();
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(14);
        input.setHint(hint);
        input.setContentDescription(hint);
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setPadding(dp(12), 0, dp(8), 0);
        input.setBackground(shape(PANEL, 14, STROKE));
        input.setText(initial);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { change.accept(text.toString()); }
            @Override public void afterTextChanged(Editable text) {}
        });
        controls.addView(input, new LinearLayout.LayoutParams(0, dp(46), 1));
        space(controls, 7);
        TextView clear = button("×", false, () -> { input.setText(""); hideKeyboard(input); });
        clear.setContentDescription("清空筛选");
        controls.addView(clear, new LinearLayout.LayoutParams(dp(46), dp(46)));
        parent.addView(controls);
    }

    private void choose(String title, String[] values, int current, java.util.function.IntConsumer change) {
        new AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(values, current, (dialog, which) -> {
            dialog.dismiss(); change.accept(which);
        }).setNegativeButton("取消", null).show();
    }

    private void confirm(String title, String message, Runnable action) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setNegativeButton("取消", null)
                .setPositiveButton("确认", (dialog, which) -> action.run()).show();
    }

    private TextView chip(String value, Runnable action) {
        TextView chip = button(value, false, action);
        chip.setTextSize(13);
        chip.setTextColor(VIOLET);
        chip.setSingleLine(true);
        chip.setMinHeight(dp(40));
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setPadding(dp(5), dp(5), dp(5), dp(5));
        android.graphics.drawable.Drawable arrow = getDrawable(R.drawable.ic_dropdown).mutate();
        arrow.setTint(VIOLET);
        arrow.setBounds(0, 0, dp(9), dp(9));
        chip.setCompoundDrawablePadding(dp(3));
        chip.setCompoundDrawablesRelative(null, null, arrow, null);
        chip.setBackground(touch(SURFACE_LOW, 15, STROKE));
        return chip;
    }
    private TextView button(String value, boolean primary, Runnable action) {
        TextView text = label(value, 14, primary ? BG : INK, true);
        text.setGravity(Gravity.CENTER);
        text.setMinHeight(dp(48));
        text.setPadding(dp(7), dp(5), dp(7), dp(5));
        text.setBackground(touch(primary ? GREEN : PANEL, 16, primary ? 0 : STROKE));
        text.setOnClickListener(view -> action.run());
        text.setFocusable(true);
        return text;
    }

    private TextView label(String value, int size, int color, boolean strong) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return text;
    }

    private GradientDrawable shape(int color, int radius, int border) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(color);
        result.setCornerRadius(dp(radius));
        if (border != 0) result.setStroke(dp(1), border);
        return result;
    }

    private RippleDrawable touch(int color, int radius, int border) {
        return new RippleDrawable(ColorStateList.valueOf(0x38ffffff), shape(color, radius, border), shape(Color.WHITE, radius, 0));
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout insetColumn(int sides, int top, int bottom) {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(sides), dp(top), dp(sides), dp(bottom));
        return column;
    }

    private void gap(LinearLayout parent, int size) { parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(size))); }
    private void space(LinearLayout parent, int size) { parent.addView(new View(this), new LinearLayout.LayoutParams(dp(size), 1)); }
    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private LinearLayout.LayoutParams flexible() { return new LinearLayout.LayoutParams(-1, 0, 1); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private int index(String[] values, String value) {
        for (int position = 0; position < values.length; position++) if (values[position].equals(value)) return position;
        return 0;
    }

    private static int option(int[] values, int value) {
        for (int position = 0; position < values.length; position++) if (values[position] == value) return position;
        return 0;
    }

    private void hideKeyboard(View view) {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(view.getWindowToken(), 0);
    }

    void toast(String message) { if (!isDestroyed()) Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }
}
