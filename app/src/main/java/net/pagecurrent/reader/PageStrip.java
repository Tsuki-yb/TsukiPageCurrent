package net.pagecurrent.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.IntConsumer;

final class PageStrip extends RecyclerView {
    record Viewport(int position, int offset) {}

    record Tile(String title, String detail, String label, ReaderRepository.Media media) {}
    interface Source {
        int size();
        Tile tile(int position);
        default java.util.List<String> tags(int position) { return java.util.Collections.emptyList(); }
        default void searchTag(String tag) {}
    }

    private static final int COVER_GUTTER = 4;
    private static final int COVER_RADIUS = 9;

    private final ReaderRepository repo;
    private final Executor decoder;
    private final Source source;
    private final boolean browse;
    private final boolean showImages;
    private final int columns;
    private final int ahead;
    private final IntConsumer click;
    private final LinearLayoutManager layout;
    private final Map<Integer, ReaderRepository.Ticket> requests = new HashMap<>();
    private final LruCache<Integer, File> ready = new LruCache<>(256);
    private final Map<Integer, Float> ratios = new HashMap<>();
    private final Map<Integer, String> failed = new HashMap<>();
    private final Set<Integer> repaired = new HashSet<>();
    private final Adapter<ViewHolder> tiles;
    private final Runnable windowChanged;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean disposed;
    private boolean scrolledForward;
    private View header;
    private View footer;
    private int knownWidth;
    private int anchorPosition = NO_POSITION;
    private float anchorFraction;
    private boolean dragged;

    PageStrip(Context context, ReaderRepository repo, Executor decoder, Source source, boolean browse,
              boolean showImages, int columns, int ahead, IntConsumer click, Runnable windowChanged) {
        super(context);
        this.repo = repo;
        this.decoder = decoder;
        this.source = source;
        this.browse = browse;
        this.showImages = showImages;
        this.columns = columns;
        this.ahead = ahead;
        this.click = click;
        this.windowChanged = windowChanged;
        if (columns == 1) {
            layout = new LinearLayoutManager(context);
        } else {
            GridLayoutManager grid = new GridLayoutManager(context, columns);
            grid.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
                @Override public int getSpanSize(int position) { return auxiliaryView(position) != null ? columns : 1; }
            });
            layout = grid;
        }
        layout.setItemPrefetchEnabled(false);
        setLayoutManager(layout);
        setItemAnimator(null);
        setItemViewCacheSize(3);
        setOverScrollMode(OVER_SCROLL_NEVER);
        setBackgroundColor(browse ? ReaderUi.palette(getContext()).paper() : ReaderUi.NIGHT);
        if (browse) {
            setPadding(dp(12), 0, dp(12), 0);
        }
        tiles = new Adapter<>() {
            @NonNull @Override public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                if (type == 1) {
                    FrameLayout frame = new FrameLayout(getContext());
                    frame.setLayoutParams(new RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
                    return new ViewHolder(frame) {};
                }
                return new Holder();
            }
            @Override public int getItemViewType(int position) { return auxiliaryView(position) == null ? 0 : 1; }
            @Override public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
                if (holder instanceof Holder artwork) {
                    artwork.bind(position - headerCount());
                } else {
                    View panel = auxiliaryView(position);
                    if (panel != null && panel.getParent() != holder.itemView) {
                        if (panel.getParent() instanceof ViewGroup previous) previous.removeView(panel);
                        FrameLayout frame = (FrameLayout) holder.itemView;
                        frame.removeAllViews();
                        frame.addView(panel, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
                    }
                }
            }
            @Override public int getItemCount() { return headerCount() + source.size() + (footer == null ? 0 : 1); }
            @Override public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
                if (holder instanceof Holder artwork && artwork.bound != NO_POSITION) artwork.paint(artwork.bound);
                scheduleWindow();
            }
            @Override public void onViewRecycled(@NonNull ViewHolder holder) {
                if (holder instanceof Holder artwork) artwork.recycle();
            }
        };
        setAdapter(tiles);
        addOnScrollListener(new OnScrollListener() {
            @Override public void onScrollStateChanged(@NonNull RecyclerView list, int state) {
                if (state == SCROLL_STATE_DRAGGING) { anchorPosition = NO_POSITION; dragged = true; }
            }
            @Override public void onScrolled(@NonNull RecyclerView list, int dx, int dy) {
                if (dy > 0 && getScrollState() != SCROLL_STATE_IDLE) scrolledForward = true;
                scheduleWindow();
            }
        });
        addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int width = right - left;
            if (knownWidth != 0 && width != knownWidth) post(() -> { if (!disposed) tiles.notifyDataSetChanged(); });
            knownWidth = width;
            scheduleWindow();
        });
    }

    private final Runnable sync = this::synchronizeWindow;

    private void scheduleWindow() { removeCallbacks(sync); if (!disposed) post(sync); }
    private int headerCount() { return header == null ? 0 : 1; }

    private View auxiliaryView(int position) {
        if (position < headerCount()) return header;
        return position == headerCount() + source.size() ? footer : null;
    }

    int first() { return Math.max(NO_POSITION, layout.findFirstVisibleItemPosition() - headerCount()); }
    int last() { return Math.max(NO_POSITION, layout.findLastVisibleItemPosition() - headerCount()); }

    Viewport viewport() {
        int position = layout.findFirstVisibleItemPosition();
        return position == NO_POSITION ? null : new Viewport(position - headerCount(), offset());
    }

    void setHeader(View view) {
        if (header != null) return;
        header = view;
        tiles.notifyItemInserted(0);
        scheduleWindow();
    }
    View tileView(int position) { return layout.findViewByPosition(position + headerCount()); }

    boolean hasVisiblePage() {
        for (int position = Math.max(0, first()); position <= Math.min(last(), source.size() - 1); position++) {
            if (findViewHolderForAdapterPosition(position + headerCount()) instanceof Holder holder && holder.art.getDrawable() != null) return true;
        }
        return false;
    }
    void setFooter(View view) {
        if (footer != null) return;
        footer = view;
        tiles.notifyItemInserted(headerCount() + source.size());
        scheduleWindow();
    }
    boolean consumeForwardScroll() {
        boolean changed = scrolledForward;
        scrolledForward = false;
        return changed;
    }
    int offset() {
        View view = layout.findViewByPosition(layout.findFirstVisibleItemPosition());
        if (view == null) return 0;
        RecyclerView.LayoutParams params = (RecyclerView.LayoutParams) view.getLayoutParams();
        return layout.getDecoratedTop(view) - params.topMargin - getPaddingTop();
    }
    float pageFraction() {
        View view = layout.findViewByPosition(first() + headerCount());
        if (!ratios.containsKey(first()) || view == null || view.getHeight() == 0) return -1;
        return Math.max(0f, Math.min(.999f, (float) -view.getTop() / view.getHeight()));
    }

    boolean restoringAnchor() { return anchorPosition != NO_POSITION; }
    boolean consumeDrag() { boolean value = dragged; dragged = false; return value; }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (browse) setPreserveFocusAfterLayout(true);
    }

    void jump(int position, int offset) {
        stopScroll();
        if (browse) setPreserveFocusAfterLayout(false);
        anchorPosition = NO_POSITION;
        layout.scrollToPositionWithOffset(position + headerCount(), offset);
        scheduleWindow();
    }

    void jumpFraction(int position, float fraction) {
        jump(position, 0);
        if (fraction > 0f) {
            anchorPosition = position;
            anchorFraction = Math.min(fraction, .999f);
        }
    }

    void appended(int from, int count) {
        if (count > 0) tiles.notifyItemRangeInserted(from + headerCount(), count);
        scheduleWindow();
    }

    void replaced() {
        requests.values().forEach(ReaderRepository.Ticket::cancel);
        requests.clear();
        ready.evictAll();
        ratios.clear();
        failed.clear();
        repaired.clear();
        tiles.notifyDataSetChanged();
        scheduleWindow();
    }

    private void synchronizeWindow() {
        if (disposed) return;
        Float aspect = ratios.get(anchorPosition);
        if (aspect != null && getWidth() > 0) {
            layout.scrollToPositionWithOffset(anchorPosition + headerCount(), -Math.round(getWidth() * aspect * anchorFraction));
            anchorPosition = NO_POSITION;
            return;
        }
        int first = Math.max(0, first());
        int last = last();
        if (showImages && first >= 0 && last >= first) {
            int end = Math.min(source.size() - 1, last + ahead);
            for (int position : new HashSet<>(requests.keySet())) {
                if (position < first || position > end) requests.remove(position).cancel();
            }
            failed.keySet().removeIf(position -> position < first || position > end);
            for (int position = first; position <= end; position++) request(position, position <= last ? 1 : 4);
        }
        windowChanged.run();
    }

    private void request(int position, int priority) {
        if (ready.get(position) != null || failed.containsKey(position) || repo.bitmaps.get(imageKey(position)) != null) return;
        if (requests.containsKey(position)) { requests.get(position).promote(priority); return; }
        Tile tile = source.tile(position);
        requests.put(position, repo.image(tile.media(), priority, (file, error) -> {
            requests.remove(position);
            if (disposed) return;
            if (error == null) ready.put(position, file);
            else failed.put(position, StorageSpace.isFull(error) ? "存储空间不足 · 腾出空间后点此重试" : "图片加载失败 · 点此重试");
            View child = tileView(position);
            if (child != null && getChildViewHolder(child) instanceof Holder holder) holder.paint(position);
            else if (error == null && position <= last() + Math.min(ahead, browse ? columns : 2)) {
                repo.bitmaps.prepare(imageKey(position), file);
            }
        }));
    }

    private PageBitmaps.Key imageKey(int position) {
        int width = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        return PageBitmaps.key(source.tile(position).media(), width / columns, browse ? 1600 : 4096);
    }

    void dispose() {
        disposed = true;
        removeCallbacks(sync);
        requests.values().forEach(ReaderRepository.Ticket::cancel);
        requests.clear();
        ready.evictAll();
        ratios.clear();
        setAdapter(null);
    }

    private final class Holder extends ViewHolder {
        final FrameLayout root;
        final Artwork art;
        final TextView caption;
        final TextView details;
        final TagStrip tags;
        final LinearLayout textOverlay;
        final TextView placeholder;
        int revision;
        int bound = NO_POSITION;
        ReaderRepository.Media media;
        PageBitmaps.Key decoding;
        Future<?> decodeTask;

        Holder() {
            super(new FrameLayout(getContext()));
            root = (FrameLayout) itemView;
            RecyclerView.LayoutParams frameParams = new RecyclerView.LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT);
            if (browse) frameParams.setMargins(dp(COVER_GUTTER), dp(3), dp(COVER_GUTTER), dp(9));
            root.setLayoutParams(frameParams);
            art = new Artwork(getContext());
            art.setScaleType(browse ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_XY);
            art.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

            FrameLayout artwork = browse ? new FrameLayout(getContext()) : root;
            artwork.addView(art, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            placeholder = ReaderUi.text(getContext(), "", 13,
                    browse ? ReaderUi.palette(getContext()).secondary() : ReaderUi.NIGHT_SECONDARY, false);
            placeholder.setGravity(Gravity.CENTER);
            placeholder.setPadding(dp(8), dp(8), dp(8), dp(8));
            artwork.addView(placeholder, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT,
                    LayoutParams.WRAP_CONTENT, Gravity.CENTER));

            caption = ReaderUi.text(getContext(), "", columns == 1 ? 18 : 15, ReaderUi.palette(getContext()).text(), true);
            caption.setMaxLines(2);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            details = ReaderUi.text(getContext(), "", 12, ReaderUi.palette(getContext()).secondary(), false);
            details.setMaxLines(1);
            details.setEllipsize(TextUtils.TruncateAt.END);
            textOverlay = new LinearLayout(getContext());
            textOverlay.setOrientation(LinearLayout.VERTICAL);
            tags = browse ? new TagStrip(getContext(), source::searchTag) : null;
            if (browse) {
                root.setBackground(ReaderUi.ripple(getContext(), Color.TRANSPARENT, ReaderUi.RADIUS, 0));
                root.setClipToOutline(true);
                LinearLayout gallery = new LinearLayout(getContext());
                gallery.setOrientation(LinearLayout.VERTICAL);
                ReaderUi.Palette palette = ReaderUi.palette(getContext());
                artwork.setBackground(ReaderUi.shape(getContext(), palette.tonal(), COVER_RADIUS, 0));
                artwork.setClipToOutline(true);
                artwork.setForeground(ReaderUi.shape(getContext(), Color.TRANSPARENT, COVER_RADIUS, palette.inputOutline()));
                artwork.setVisibility(showImages ? VISIBLE : GONE);
                gallery.addView(artwork, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT));
                int inset = columns == 1 ? 13 : 8;
                textOverlay.setPadding(dp(inset), dp(8), dp(inset), dp(7));
                textOverlay.setMinimumHeight(dp(58));
                textOverlay.addView(caption);
                textOverlay.addView(details);
                textOverlay.addView(tags);
                gallery.addView(textOverlay, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                        LayoutParams.WRAP_CONTENT));
                root.addView(gallery, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
            } else root.setBackgroundColor(Color.BLACK);
            root.setOnClickListener(view -> { if (bound != NO_POSITION) click.accept(bound); });
            textOverlay.setOnClickListener(view -> root.performClick());
            placeholder.setOnClickListener(view -> {
                if (bound != NO_POSITION && failed.remove(bound) != null) { repaired.remove(bound); paint(bound); request(bound, 1); }
                else if (bound != NO_POSITION) click.accept(bound);
            });
        }

        void bind(int position) {
            Tile tile = source.tile(position);
            if (bound != position || !tile.media().equals(media)) recycle();
            bound = position;
            media = tile.media();
            art.aspect = ratios.getOrDefault(position, ReaderRepository.COVER_ASPECT);
            textOverlay.setVisibility(browse ? VISIBLE : GONE);
            caption.setText(tile.title());
            details.setText(tile.detail());
            if (tags != null) tags.bind(source.tags(position));
            details.setVisibility(tile.detail().isEmpty() ? GONE : VISIBLE);
            root.setContentDescription(browse ? tile.title() + " " + tile.detail() : tile.label());
            paint(position);
        }

        void paint(int position) {
            if (bound != position || disposed) return;
            if (!showImages) { placeholder.setVisibility(GONE); return; }
            PageBitmaps.Key key = imageKey(position);
            Bitmap instant = repo.bitmaps.get(key);
            if (instant != null) {
                showBitmap(position, instant);
                return;
            }
            if (key.equals(decoding)) return;
            File file = ready.get(position);
            if (file == null) {
                if (art.getDrawable() != null) return;
                placeholder.setVisibility(VISIBLE);
                placeholder.setText(failed.getOrDefault(position, source.tile(position).label()));
                return;
            }
            decoding = key;
            int serial = ++revision;
            Runnable work = () -> {
                Bitmap bitmap = repo.bitmaps.decode(key, file);
                ui.post(() -> {
                    if (disposed || bound != position || revision != serial) return;
                    decoding = null;
                    if (bitmap != null) showBitmap(position, bitmap);
                    else {
                        ready.remove(position);
                        failed.put(position, "图片加载失败 · 点此重试");
                        repo.invalidateImage(media, file, () -> {
                            if (disposed || bound != position || revision != serial || !repaired.add(position)
                                    || failed.remove(position) == null) return;
                            request(position, 1);
                        });
                        paint(position);
                    }
                });
            };
            try {
                if (decoder instanceof ThreadPoolExecutor executor) decodeTask = executor.submit(work);
                else decoder.execute(work);
            } catch (RejectedExecutionException busy) {
                decoding = null;
                ui.postDelayed(() -> { if (!disposed && bound == position && revision == serial) paint(position); }, 60);
            }
        }

        void showBitmap(int position, Bitmap bitmap) {
            if (!browse) {
                art.aspect = (float) bitmap.getHeight() / bitmap.getWidth();
                ratios.put(position, art.aspect);
                if (position == anchorPosition) scheduleWindow();
            }
            if (!(art.getDrawable() instanceof android.graphics.drawable.BitmapDrawable drawable)
                    || drawable.getBitmap() != bitmap) {
                art.setImageBitmap(bitmap);
                art.requestLayout();
            }
            placeholder.setVisibility(GONE);
        }

        void recycle() {
            revision++;
            if (decodeTask != null) {
                decodeTask.cancel(false);
                if (decoder instanceof ThreadPoolExecutor executor && decodeTask instanceof Runnable queued) executor.remove(queued);
                decodeTask = null;
            }
            bound = NO_POSITION;
            media = null;
            decoding = null;
            art.setImageDrawable(null);
            art.requestLayout();
        }
    }

    private final class Artwork extends ImageView {
        private final Path coverClip = browse ? new Path() : null;
        float aspect = ReaderRepository.COVER_ASPECT;

        Artwork(Context context) { super(context); }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            if (coverClip != null) {
                coverClip.reset();
                int radius = dp(COVER_RADIUS);
                coverClip.addRoundRect(0, 0, width, height, radius, radius, Path.Direction.CW);
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (coverClip == null || canvas.isHardwareAccelerated()) {
                super.onDraw(canvas);
                return;
            }
            int saved = canvas.save();
            canvas.clipPath(coverClip);
            super.onDraw(canvas);
            canvas.restoreToCount(saved);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int aspectWidth = width;
            if (browse) {
                int gridWidth = layout.getWidth() - PageStrip.this.getPaddingLeft() - PageStrip.this.getPaddingRight();
                int columnWidth = gridWidth / columns - 2 * dp(COVER_GUTTER);
                // Divide the grid once so different span widths cannot round to different heights.
                if (columnWidth > 0) aspectWidth = columnWidth;
            }
            int height = showImages ? Math.max(1, Math.round(aspectWidth * aspect)) : dp(78);
            setMeasuredDimension(width, height);
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
