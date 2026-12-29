package net.pagecurrent.reader;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.ImageView;
import androidx.recyclerview.widget.GridLayoutManager;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.UUID;
import java.util.function.Predicate;

public final class ReaderSmoke extends Instrumentation {
    private String liveAlbum;
    private int livePages;
    private int proxyPort;
    private String scenario;
    private static final String FIXTURE = """
            from PIL import Image, ImageDraw
            from shutil import copyfile
            import time
            body_calls = 0
            catalogue_calls = 0
            search_calls = []

            def search(keyword, mode, order, period, page, ranking=False):
                search_calls.append((keyword, mode, order, period, page))
                if keyword:
                    prefix = '关键词命中'
                else:
                    prefix = {'tf': '离线验收样例', 'mr': '最新验收', 'mv': '浏览验收 ' + period, 'mp': '图片验收'}[order]
                numbers = (1,) if page == 1 else range(2, 13)
                rows = [dict(id=str(number), title=f'{prefix} {number}', tags=['QA'], author='参考作者') for number in numbers]
                return _json(dict(items=rows, next=2 if page == 1 and not keyword else 0, ranking=False))

            def album_index(album_id, refresh=False):
                global catalogue_calls
                catalogue_calls += 1
                return _json(dict(book=dict(id=album_id, title='离线验收样例 1', tags=['QA'],
                                            works=['验收原作'], characters=['验收角色']), author='QA',
                             parts=['1', '2']))

            def recommend(seeds_json, page, personal, activity_json='[]'):
                seeds = json.loads(seeds_json)
                if personal and not seeds:
                    return _json(dict(items=[dict(id='12', title='点赞兜底', tags=['QA'])], next=0, fallback=True))
                return _json(dict(items=[dict(id='12' if personal else '14', title='收藏推荐验收' if personal else '相似推荐验收', tags=['QA'])],
                                  next=0))

            def pages_for_chapter(chapter_id):
                if chapter_id == '2':
                    time.sleep(1.5)
                numbers = (1, 2) if chapter_id == '1' else (3,)
                rows = [dict(key=f'p-101-{number}', url=f'https://example.test/{number}', scramble=1) for number in numbers]
                return _json(dict(title='上' if chapter_id == '1' else '下', pages=rows))

            def fetch_preview(album_id, target):
                if album_id == '1':
                    image = Image.new('RGB', (480, 2800), '#de1133')
                    ImageDraw.Draw(image).rectangle((0, 0, 479, 710), fill='#c6f087')
                    image.save(target, format='PNG')
                else:
                    _draw(int(album_id), target)
                return _json(dict(url=f'https://example.test/cover/{album_id}', scramble=1))

            def fetch_image(url, target):
                global body_calls
                body_calls += 1
                _draw(int(url.rsplit('/', 1)[-1]), target)

            def decode_image(source, url, scramble, target):
                copyfile(source, target)

            def _draw(number, target):
                image = Image.new('RGB', (480, 660), (30+number*5, 42, 76))
                draw = ImageDraw.Draw(image)
                draw.rounded_rectangle((38, 48, 442, 612), radius=30, fill='#c6f087')
                draw.rectangle((74, 184, 406, 560), fill='#232941')
                draw.text((80, 108), f'TPC        {number:02}', fill='#232941', font_size=30)
                image.save(target, format='PNG')
            """;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        liveAlbum = args.getString("liveAlbum");
        if (liveAlbum != null) livePages = Integer.parseInt(args.getString("livePages", "0"));
        proxyPort = Integer.parseInt(args.getString("proxyPort", "0"));
        scenario = args.getString("scenario", "");
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        MainActivity activity = null;
        Uri document = null;
        Context context = getTargetContext();
        try {
            if (scenario.equals("top-controls")) {
                verifyTopControls(context);
                result.putString("stream", "\nPASS top-controls: discovery, reader, shelf tabs, settings and cache navigation\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("scroll-header")) {
                verifyScrollingHeader(context);
                result.putString("stream", "\nPASS scroll-header: header scrolls away, book and navigation return, tab jumps to search\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("theme")) {
                verifyAppearance(context);
                result.putString("stream", "\nPASS theme: default dark, light override, live system changes and retained navigation\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("filters")) {
                verifyFilters(context);
                result.putString("stream", "\nPASS filters: clickable tags, unions, intersections, pagination, shelf and saved searches\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("network")) {
                verifyNetworkTransport(context);
                result.putString("stream", "\nPASS network: Android HTTPS CONNECT route and connection error display\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("cover-grid")) {
                verifyCoverGrid(context);
                result.putString("stream", "\nPASS cover-grid: equal-height two- and three-column crops, clipped corners and outlined frames\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("covers")) {
                verifyCoverThumbnails(context);
                result.putString("stream", "\nPASS covers: local resume crop, cached favorites, visible-only fallback and offline placeholder\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("layout")) {
                verifyPresentation(context);
                result.putString("stream", "\nPASS layout: responsive masthead, navigation, empty shelf and settings\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("pressure")) {
                verifyStoragePressure(context);
                result.putString("stream", "\nPASS pressure: storage reserve, offline resume, PNG repair and cache clear isolation\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (scenario.equals("switches")) {
                verifyRapidSwitches(context);
                result.putString("stream", "\nPASS switches: late search, cached pagination, book switching and PDF ownership\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (!scenario.isEmpty() && liveAlbum == null) {
                verifyResilience(context);
                result.putString("stream", "\nPASS " + scenario + ": chapter gaps, stable anchors and durable offline cache\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            if (liveAlbum != null) {
                verifyLive(context);
                result.putString("stream", scenario.equals("behavior-live")
                        ? "\nPASS LIVE: click-only personalized recommendations and related cards\n"
                        : "\nPASS LIVE: rankings, personalized recommendations, related covers, first preview only, JM ID search, catalogue, full reading, favorite, history, and real-image PDF\n");
                finish(Activity.RESULT_OK, result);
                return;
            }
            verifyLauncherIcon(context);
            ReaderStore store = new ReaderStore(context);
            context.getSharedPreferences("pagecurrent", Context.MODE_PRIVATE).edit()
                    .putBoolean("accepted", true).remove("mit_notice_v1").apply();
            try (BufferedReader license = new BufferedReader(new InputStreamReader(
                    context.getAssets().open("LICENSE"), StandardCharsets.UTF_8))) {
                verify("MIT License".equals(license.readLine()), "MIT text missing from APK");
            }
            store.previews(true);
            store.recommendation(ReaderStore.Query.HOME);
            store.columns(2);
            store.previewRows(0);
            store.readerAhead(0);
            store.cacheDays(30);
            store.learnRecommendations(true);
            store.clearRecommendationActivity();
            store.clear("favorites");
            store.clear("reading");
            store.clear("queries");
            store.clear("offline");
            store.remember(new ReaderStore.Query("离线历史测试", "tag", "tf", "a"));
            File cacheRoot = new File(context.getFilesDir(), "book-cache");
            BookCache disk = new BookCache(cacheRoot, new File(context.getCacheDir(), "pages"), 30);
            disk.clear(null, null);
            new ResultCache(new File(context.getCacheDir(), "result-pages")).clear();
            Python.start(new AndroidPlatform(context));
            Python python = Python.getInstance();
            PyObject module = python.getModule("jm_bridge");
            python.getBuiltins().callAttr("exec", FIXTURE, module.get("__dict__"));
            File converted = new File(context.getCacheDir(), "qa-webp.png");
            python.getBuiltins().callAttr("exec", """
                    from java import jclass
                    bmp = jclass('android.graphics.Bitmap')
                    config = jclass('android.graphics.Bitmap$Config')
                    fmt = jclass('android.graphics.Bitmap$CompressFormat')
                    memory = jclass('java.io.ByteArrayOutputStream')()
                    sample = bmp.createBitmap(36, 58, config.ARGB_8888)
                    sample.eraseColor(-19712)
                    assert sample.compress(fmt.WEBP, 80, memory)
                    data = bytes(item & 255 for item in memory.toByteArray())
                    _android_webp(data, 'https://example.test/media/photos/1/00001.webp', 1000, _test_path)
                    assert Image.open(_test_path).size == (36, 58)
                    sample.recycle()
                    """, module.get("__dict__"), locals(python, converted));

            Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity = (MainActivity) startActivitySync(intent);
            MainActivity launched = activity;
            await(() -> locate(launched, exact("月流")) != null
                    && locate(launched, exact("TPC（TsukiPageCurrent）")) != null
                    && locate(launched, exact("MIT 许可与免责声明")) != null, "updated first-launch notice");
            verify(!store.noticeAccepted(), "notice accepted without user action");
            screenshot(launched, "qa-welcome.png");
            click(launched, exact("我已年满 18 岁，已阅读并继续"), false);
            verify(store.noticeAccepted(), "notice confirmation not recorded");
            await(() -> locate(launched, exact("离线验收样例 1")) != null, "recommendation cards");
            verify(locate(launched, exact("作者：参考作者")) != null && locate(launched, exact("QA")) != null,
                    "search card exposes author and tag");
            File firstCover = new File(cacheRoot, "1/COVER/c-1.png");
            await(firstCover::isFile, "first preview");
            Bitmap cover = BitmapFactory.decodeFile(firstCover.getAbsolutePath());
            try {
                verify(cover.getHeight() <= Math.round(cover.getWidth() * ReaderRepository.COVER_ASPECT),
                        "long source is visible beyond the first preview");
                verify(cover.getPixel(20, cover.getHeight() - 2) == 0xffc6f087, "preview shows later panels");
            } finally { cover.recycle(); }
            verify(locate(launched, exact("推荐")) != null && locate(launched, exact("热门推荐")) == null,
                    "recommendation heading");
            verify(module.get("body_calls").toInt() == 0 && module.get("catalogue_calls").toInt() == 0,
                    "homepage opened the reader or downloaded body images");
            verify(module.get("search_calls").asList().size() == 1, "initial layout requested another result page");
            click(launched, exact("最多点赞"), false);
            selectDialogItem("最新发布");
            await(() -> locate(launched, exact("最新验收 1")) != null, "latest recommendations without submitting");
            click(launched, exact("全部时间"), false);
            selectDialogItem("本周");
            await(() -> locate(launched, exact("浏览验收 w 1")) != null, "weekly views recommendations");
            click(launched, exact("最多浏览"), false);
            selectDialogItem("图片最多");
            await(() -> locate(launched, exact("图片验收 1")) != null, "picture count recommendations");
            click(launched, exact("图片最多"), false);
            selectDialogItem("为你推荐");
            await(() -> locate(launched, exact("点赞兜底")) != null, "personal recommendations without favorites");
            typeFilter(launched, "名称/标签/ID", "测试");
            click(launched, exact("最多点赞"), false);
            selectDialogItem("最新发布");
            await(() -> locate(launched, exact("最新发布")) != null, "staged keyword ordering");
            verify(locate(launched, exact("点赞兜底")) != null, "changing filters with typed keyword submitted it");
            click(launched, exact("搜索"), false);
            await(() -> locate(launched, exact("关键词命中 1")) != null, "keyword search after recommendation");
            typeFilter(launched, "名称/标签/ID", "");
            click(launched, view -> view.getId() == R.id.discover_order, false);
            selectDialogItem("最多点赞");
            await(() -> locate(launched, exact("离线验收样例 1")) != null, "return to recommendations");
            click(launched, view -> view instanceof TextView text && text.getText().toString().startsWith("继续加载"), false);
            await(() -> new File(cacheRoot, "2/COVER/c-2.png").isFile(), "manually load next results");
            verify(locate(launched, view -> view instanceof PageStrip strip && strip.getLayoutManager()
                    instanceof GridLayoutManager grid && grid.getSpanCount() == 2) != null, "two-column layout");
            verify(!new File(cacheRoot, "11/COVER/c-11.png").exists(), "unseen preview was requested");
            screenshot(launched, "qa-discovery.png");
            verifyRewindUsesDecodedImage(launched, 8);
            disk.saveJson("1", "1.json", new JSONObject().put("title", "旧版空章节")
                    .put("pages", new JSONArray()), null, disk.epoch());
            click(launched, exact("离线验收样例 1"), true);
            await(() -> locate(launched, exact("章节加载中 · 1 / 2")) != null, "first chapter shown before late chapters");
            await(() -> locate(launched, exact("目录已就绪 · 点此缓存全册")) != null, "ready to cache");
            verify(locate(launched, exact("作者：QA  ·  2 章  ·  JM 1")) != null && locate(launched, exact("QA")) != null,
                    "reader metadata is visible without opening details");
            File lastPage = new File(cacheRoot, "1/PAGES/p-101-3.png");
            verify(!lastPage.exists(), "zero reader look-ahead loaded an unseen page");
            await(() -> new File(cacheRoot, "14/COVER/c-14.png").isFile(), "related cover prepared during reading");
            verify(locate(launched, exact("相似推荐验收")) == null, "related results should stay at the end");
            click(launched, exact("目录已就绪 · 点此缓存全册"), false);
            await(() -> locate(launched, exact("全册已缓存 · 点击漫画可隐藏工具栏")) != null, "full album preloading");
            screenshot(launched, "qa-reader.png");
            verify(lastPage.isFile(), "last chapter was not loaded");
            verifyRewindUsesDecodedImage(launched, 2);
            await(() -> store.recommendationActivity().contains("\"engaged\":")
                    && !store.recommendationActivity().contains("\"engaged\":0"), 270, "sustained reading strength recorded");
            JSONObject interaction = new JSONArray(store.recommendationActivity()).getJSONObject(0);
            verify(interaction.getString("id").equals("1") && interaction.getLong("opened") > 0
                    && interaction.getJSONArray("works").getString(0).equals("验收原作"),
                    "click and reading signal should use enriched catalogue metadata");
            click(launched, view -> "切换收藏".contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription()), false);
            verify(store.favorite("1") && store.progress("1") != null, "favorites or reading position missing");
            ReaderStore.Book stored = store.favorites().get(0);
            verify(stored.works().contains("验收原作") && stored.characters().contains("验收角色"),
                    "favorite should preserve recommendation metadata");
            runOnMainSync(() -> {
                PageStrip pages = (PageStrip) find(launched.getWindow().getDecorView(), view -> view instanceof PageStrip);
                pages.jump(3, 0);
            });
            await(() -> locate(launched, exact("相似推荐验收")) != null, "related books at end of reader");
            await(() -> locate(launched, view -> view instanceof ImageView image
                    && "首图 · JM 14".equals(image.getContentDescription())
                    && image.getDrawable() instanceof BitmapDrawable) != null, "related cover visible at end");

            ContentValues metadata = new ContentValues();
            metadata.put(MediaStore.Downloads.DISPLAY_NAME, "TPC-smoke.pdf");
            metadata.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
            document = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, metadata);
            verify(document != null, "no test document URI");
            Uri output = document;
            IntentFilter filter = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
            filter.addCategory(Intent.CATEGORY_OPENABLE);
            filter.addDataType("application/pdf");
            addMonitor(filter, new ActivityResult(Activity.RESULT_OK,
                    new Intent().setData(output)), true);
            click(launched, exact("保存 PDF"), false);
            await(() -> validPdf(context, output), "saved and renderable PDF");
            click(launched, view -> view.getId() == R.id.nav_back, false);
            click(launched, view -> view.getId() == R.id.nav_discover, false);
            await(() -> locate(launched, exact("最多点赞")) != null, "return to the header before changing order");
            click(launched, exact("最多点赞"), false);
            selectDialogItem("为你推荐");
            await(() -> locate(launched, exact("收藏推荐验收")) != null, "personal recommendations based on favorite");
            click(launched, view -> view.getId() == R.id.nav_library, false);
            await(() -> locate(launched, exact("离线验收样例 1")) != null, "favorite shown in library");
            screenshot(launched, "qa-library.png");
            typeFilter(launched, "筛选标题、标签或 JM ID", "JM 99999");
            verify(locate(launched, exact("没有匹配记录")) != null, "favorite can be filtered out");
            typeFilter(launched, "筛选标题、标签或 JM ID", "ＪＭ １ QA");
            verify(locate(launched, exact("离线验收样例 1")) != null, "normalized title and tag filter");
            click(launched, exact("观看历史"), false);
            typeFilter(launched, "筛选标题、标签或 JM ID", "样例");
            verify(locate(launched, exact("离线验收样例 1")) != null, "reading history filter");
            click(launched, exact("搜索历史"), false);
            typeFilter(launched, "筛选关键词、搜索范围或排序", "历史 标签");
            verify(locate(launched, exact("离线历史测试")) != null, "search history filter");
            click(launched, view -> view.getId() == R.id.nav_settings, false);
            await(() -> locate(launched, exact("搜索首图")) != null, "settings screen");
            screenshot(launched, "qa-settings.png");
            click(launched, exact("缓存管理"), true);
            await(() -> locate(launched, exact("离线验收样例 1")) != null, "per-book cache listing");
            screenshot(launched, "qa-cache.png");

            python.getBuiltins().callAttr("exec", """
                    def unavailable(*args):
                        raise AssertionError('Network endpoint requested in offline test')
                    search = album_index = pages_for_chapter = fetch_preview = fetch_image = unavailable
                    """, module.get("__dict__"));
            runOnMainSync(launched::finish);
            activity = (MainActivity) startActivitySync(intent);
            MainActivity reopened = activity;
            click(reopened, view -> view.getId() == R.id.nav_library, false);
            click(reopened, exact("离线验收样例 1"), true);
            await(() -> locate(reopened, exact("目录已就绪 · 点此缓存全册")) != null, "disk-only catalog after activity restart");
            click(reopened, exact("目录已就绪 · 点此缓存全册"), false);
            await(() -> locate(reopened, exact("全册已缓存 · 点击漫画可隐藏工具栏")) != null, "disk-only images after activity restart");
            click(reopened, view -> view.getId() == R.id.nav_back, false);
            verify(lastPage.setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(31)), "age test file");
            disk.setDays(0);
            disk.prune();
            verify(lastPage.exists(), "never expire retains an old file");
            disk.setDays(30);
            disk.prune();
            verify(!lastPage.exists(), "30-day expiry removes old file");
            disk.clear("1", BookCache.Kind.PAGES);
            verify(new File(cacheRoot, "1/CONTENTS/index.json").isFile()
                    && firstCover.isFile(), "clear only the selected cache type");
            verify(new File(cacheRoot, "2/COVER/c-2.png").isFile() && store.favorite("1"), "unrelated data preserved");
            verifyAutoLimit(context, cacheRoot, python, module);
            verifyParallelStages(context, cacheRoot, python, module);
            verifyCachedResults(context, python, module);
            result.putString("stream", "\nPASS: parallel download and decode with bounded backlog, automatic book metadata, cache refresh, rewind reuse, related thumbnail, reader, search, offline, WebP, PDF and library regressions\n");
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            result.putString("stream", "\nFAIL: " + error + "\n");
            finish(Activity.RESULT_CANCELED, result);
        } finally {
            if (document != null) context.getContentResolver().delete(document, null, null);
            if (activity != null) runOnMainSync(activity::finish);
        }
    }

    private void verifyNetworkTransport(Context context) throws Exception {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        ProxySelector before = ProxySelector.getDefault();
        AtomicReference<String> request = new AtomicReference<>();
        try (ServerSocket proxy = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            proxy.setSoTimeout(6000);
            InetSocketAddress address = new InetSocketAddress("127.0.0.1", proxy.getLocalPort());
            Thread listener = new Thread(() -> {
                try (Socket client = proxy.accept()) {
                    client.setSoTimeout(4000);
                    BufferedReader input = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
                    request.set(input.readLine());
                    String line;
                    while ((line = input.readLine()) != null && !line.isEmpty()) {}
                    client.getOutputStream().write(
                            "HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                    .getBytes(StandardCharsets.US_ASCII));
                } catch (java.io.IOException ignored) {}
            });
            listener.setDaemon(true);
            listener.start();
            ProxySelector.setDefault(new ProxySelector() {
                @Override public java.util.List<Proxy> select(URI target) {
                    return java.util.Collections.singletonList(new Proxy(Proxy.Type.HTTP, address));
                }
                @Override public void connectFailed(URI target, java.net.SocketAddress route, java.io.IOException error) {}
            });
            try {
                PyObject postman = python.getModule("tpc_network").get("MobilePostman").call();
                try {
                    postman.callAttr("get", "https://tpc-transport.invalid/check");
                    throw new AssertionError("proxy rejection was not reported");
                } catch (com.chaquo.python.PyException expected) {
                    verify(expected.getMessage().contains("ProxyError"), "proxy failure changed type");
                }
                verify(request.get() != null && request.get().startsWith("CONNECT tpc-transport.invalid:443 HTTP/"),
                        "Android proxy was not selected for the HTTPS connection");
            } finally { ProxySelector.setDefault(before); }
        }

        PyObject bridge = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", """
                from tpc_network import NetworkFailure
                def search(*args):
                    raise NetworkFailure('TIMEOUT')
                """, bridge.get("__dict__"));
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.recommendation(ReaderStore.Query.HOME);
        ResultCache.open(new File(context.getCacheDir(), "result-pages")).clear();
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        try {
            await(() -> locate(activity, exact("漫画来源响应超时 · 点此重试")) != null, "timeout displayed with retry action");
        } finally { runOnMainSync(activity::finish); }
    }

    private void verifyCoverThumbnails(Context context) throws Exception {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject bridge = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE + """

                preview_calls = []
                def search(*args):
                    return _json(dict(items=[], next=0))

                def fetch_preview(album_id, target):
                    preview_calls.append(album_id)
                    Image.new('RGB', (160, 430), '#332a9f').save(target, format='PNG')
                    return _json(dict(url='https://example.test/cover', scramble=1))
                """, bridge.get("__dict__"));

        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.clear("favorites");
        store.clear("reading");
        store.clear("offline");
        store.previews(true);
        store.recommendation(ReaderStore.Query.HOME);
        ReaderStore.Book resume = new ReaderStore.Book("70", "续读本地首图", java.util.Collections.emptyList());
        store.remember(new ReaderStore.Progress(resume, 2, 14, 0));
        for (int id = 88; id >= 71; id--) {
            store.toggle(new ReaderStore.Book(String.valueOf(id), "收藏 " + id, java.util.Collections.emptyList()));
        }
        File root = new File(context.getFilesDir(), "book-cache");
        BookCache cache = BookCache.open(root, new File(context.getCacheDir(), "pages"), 30);
        for (int id = 70; id <= 89; id++) cache.clear(String.valueOf(id), null);
        ResultCache.open(new File(context.getCacheDir(), "result-pages")).clear();
        writeCoverFixture(new File(root, "70/PAGES/a-70.png"), 700, 0xff38c475);
        writeCoverFixture(new File(root, "71/PAGES/a-71.png"), 700, 0xff38c475);
        writeCoverFixture(new File(root, "71/COVER/c-71.png"), 200, 0xff5079d4);

        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        try {
            await(() -> bitmapForCover(activity, R.id.resume_cover, "70") != null, "resume cover from cached body");
            Bitmap cropped = bitmapForCover(activity, R.id.resume_cover, "70");
            verify(cropped.getHeight() <= Math.ceil(cropped.getWidth() * ReaderRepository.COVER_ASPECT)
                    && cropped.getPixel(0, cropped.getHeight() - 2) == 0xff38c475, "resume displayed later body panels");
            await(() -> resumeCoverFillsBanner(activity), "resume cover fills the complete masthead");
            verify(bridge.get("preview_calls").asList().isEmpty(), "resume tile issued a network cover request");
            verify(!new File(root, "70/COVER/c-70.png").exists(), "resume rewrote the disk cover cache");
            screenshot(activity, "qa-resume-cover.png");

            click(activity, view -> view.getId() == R.id.nav_library, false);
            await(() -> bitmapForCover(activity, R.id.favorite_cover, "71") != null, "favorite uses its disk cover");
            verify(bitmapForCover(activity, R.id.favorite_cover, "71").getPixel(0, 0) == 0xff5079d4,
                    "favorite replaced an already cropped cover with body art");
            await(() -> bitmapForCover(activity, R.id.favorite_cover, "72") != null, "favorite fetched its visible missing cover");
            verify(new File(root, "72/COVER/c-72.png").isFile(), "favorite cover was not cached for reuse");
            java.util.List<String> requests = bridge.get("preview_calls").asList().stream().map(PyObject::toString)
                    .collect(java.util.stream.Collectors.toList());
            verify(requests.contains("72") && !requests.contains("71") && !requests.contains("88"),
                    "favorite fetched an existing or off-screen cover");
            screenshot(activity, "qa-favorite-covers.png");

            store.previews(false);
            typeFilter(activity, "筛选标题、标签或 JM ID", "JM 88");
            waitForIdleSync();
            verify(locate(activity, exact("收藏 88")) != null && bitmapForCover(activity, R.id.favorite_cover, "88") == null,
                    "uncached favorite without previews must retain its placeholder");
            store.previews(true);
            ReaderStore.Book missing = new ReaderStore.Book("89", "续读没有封面", java.util.Collections.emptyList());
            store.remember(new ReaderStore.Progress(missing, 0, 1, 0));
            click(activity, view -> view.getId() == R.id.nav_discover, false);
            await(() -> locate(activity, exact("继续阅读 · 续读没有封面")) != null, "resume remains available without its cover");
            waitForIdleSync();
            verify(bitmapForCover(activity, R.id.resume_cover, "89") == null
                    && bridge.get("preview_calls").asList().stream().noneMatch(value -> value.toString().equals("89")),
                    "missing resume thumbnail automatically used the network");
        } finally {
            runOnMainSync(activity::finish);
        }
    }

    private boolean resumeCoverFillsBanner(MainActivity activity) {
        java.util.concurrent.atomic.AtomicBoolean fillsBanner = new java.util.concurrent.atomic.AtomicBoolean();
        runOnMainSync(() -> {
            View item = find(activity.getWindow().getDecorView(), view -> view.getId() == R.id.resume_cover);
            if (item instanceof ImageView image && image.getParent() instanceof View layer && layer.getParent() instanceof View banner) {
                fillsBanner.set(image.getScaleType() == ImageView.ScaleType.CENTER_CROP && image.getWidth() > 0
                        && image.getWidth() == banner.getWidth() && image.getHeight() == banner.getHeight()
                        && layer.getLeft() == 0 && layer.getTop() == 0);
            }
        });
        return fillsBanner.get();
    }

    private Bitmap bitmapForCover(MainActivity activity, int viewId, String bookId) {
        View view = locate(activity, candidate -> candidate.getId() == viewId && bookId.equals(candidate.getTag()));
        if (view instanceof ImageView image && image.getDrawable() instanceof BitmapDrawable drawable) return drawable.getBitmap();
        return null;
    }

    private static void writeCoverFixture(File file, int height, int coverColor) throws Exception {
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new java.io.IOException("Test cache folder missing");
        Bitmap bitmap = Bitmap.createBitmap(200, height, Bitmap.Config.ARGB_8888);
        try (FileOutputStream output = new FileOutputStream(file)) {
            Canvas canvas = new Canvas(bitmap);
            canvas.drawColor(0xffc4384d);
            android.graphics.Paint paint = new android.graphics.Paint();
            paint.setColor(coverColor);
            canvas.drawRect(0, 0, bitmap.getWidth(), Math.min(height, 300), paint);
            verify(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output), "test PNG encode");
        } finally {
            bitmap.recycle();
        }
    }

    private void verifyCoverGrid(Context context) throws Exception {
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.appearance(ReaderUi.Appearance.DARK);
        store.previews(true);
        store.clear("reading");
        store.recommendation(ReaderStore.Query.HOME);
        ResultCache.open(new File(context.getCacheDir(), "result-pages")).clear();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject fixture = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE + """
                def search(*args):
                    items = [dict(id=str(n), title='封面比例验收 ' + str(n), tags=['QA'], author='验收作者')
                             for n in (301, 302, 303, 304, 305, 306)]
                    return _json(dict(items=items, next=0))

                def fetch_preview(album_id, target):
                    offset = (int(album_id) - 301) % 3
                    size = [(720, 260), (360, 1250), (510, 510)][offset]
                    ink = ['#473334', '#242c2b', '#34324a'][offset]
                    accent = ['#f5ab97', '#a8d2a7', '#bcb5e9'][offset]
                    image = Image.new('RGB', size, ink)
                    draw = ImageDraw.Draw(image)
                    w, h = size
                    draw.rectangle((w*2//5, h//10, w*3//5, min(h-1, w*4//3)), fill=accent)
                    draw.text((w*2//5 + 4, h//8), 'TPC ' + album_id, fill=ink, font_size=25)
                    image.save(target, format='PNG')
                    return _json(dict(url='https://example.test/cover/' + album_id, scramble=1))
                """, fixture.get("__dict__"));
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        for (int columns : new int[]{2, 3}) {
            store.columns(columns);
            MainActivity activity = (MainActivity) startActivitySync(intent);
            try {
                await(() -> java.util.stream.IntStream.range(0, columns)
                                .allMatch(position -> displayedBitmap(activity, position) != null),
                        "cover grid " + columns + " draws all columns");
                AtomicReference<String> failure = new AtomicReference<>();
                runOnMainSync(() -> failure.set(coverGridError(activity, columns)));
                verify(failure.get() == null, failure.get());
                captureCoverCorners(activity, columns);
                verify(fixture.get("body_calls").toInt() == 0 && fixture.get("catalogue_calls").toInt() == 0,
                        "displaying the grid only requests previews");
            } finally { runOnMainSync(activity::finish); }
        }
    }

    private void captureCoverCorners(MainActivity activity, int columns) throws Exception {
        Rect[] covers = new Rect[columns];
        AtomicReference<Bitmap> captured = new AtomicReference<>();
        runOnMainSync(() -> {
            ViewGroup content = activity.findViewById(android.R.id.content);
            PageStrip strip = strip(activity);
            for (int column = 0; column < columns; column++) {
                View cover = find(strip.tileView(column), view -> view instanceof ImageView image
                        && image.getDrawable() instanceof BitmapDrawable);
                Rect frame = new Rect();
                cover.getDrawingRect(frame);
                content.offsetDescendantRectToMyCoords(cover, frame);
                covers[column] = frame;
            }
            Bitmap buffer = Bitmap.createBitmap(content.getWidth(), content.getHeight(), Bitmap.Config.ARGB_8888);
            content.draw(new Canvas(buffer));
            captured.set(buffer);
        });
        Bitmap screen = captured.get();
        int background = ReaderUi.palette(activity).paper();
        boolean rounded = true;
        for (Rect cover : covers) {
            rounded &= screen.getPixel(cover.left + 1, cover.top + 1) == background
                    && screen.getPixel(cover.right - 2, cover.top + 1) == background
                    && screen.getPixel(cover.centerX(), cover.top) != background;
        }
        saveScreenshot(activity, "qa-cover-grid-" + columns + ".png", screen);
        verify(rounded, "rendered covers have clipped corners and a visible top edge");
    }

    private String coverGridError(MainActivity activity, int columns) {
        PageStrip strip = strip(activity);
        Rect row = new Rect();
        int height = 0;
        for (int column = 0; column < columns; column++) {
            View tile = strip.tileView(column);
            if (tile == null) return "Cover tile missing: " + column;
            ImageView cover = (ImageView) find(tile, view -> view instanceof ImageView image
                    && image.getDrawable() instanceof BitmapDrawable);
            if (cover == null) return "Cover not decoded: " + column;
            View frame = (View) cover.getParent();
            if (!frame.getClipToOutline() || frame.getForeground() == null) {
                return "Cover frame is not clipped and outlined: " + column;
            }
            Rect bounds = new Rect();
            cover.getDrawingRect(bounds);
            strip.offsetDescendantRectToMyCoords(cover, bounds);
            if (column == 0) {
                height = bounds.height();
                row.set(bounds);
            }
            if (height != bounds.height() || row.top != bounds.top || row.bottom != bounds.bottom) {
                return "Cover row is not aligned: " + column + " " + bounds + " vs " + row;
            }
            Drawable image = cover.getDrawable();
            android.graphics.RectF fitted = new android.graphics.RectF(0, 0, image.getIntrinsicWidth(), image.getIntrinsicHeight());
            cover.getImageMatrix().mapRect(fitted);
            if (fitted.left > 1 || fitted.top > 1 || fitted.right < cover.getWidth() - 1
                    || fitted.bottom < cover.getHeight() - 1) {
                return "Empty bands in cover " + column + ": " + fitted;
            }
        }
        return null;
    }

    private void verifyTopControls(Context context) throws Exception {
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.appearance(ReaderUi.Appearance.DARK);
        store.columns(2);
        store.previews(true);
        store.readerAhead(0);
        store.clear("reading");
        store.clear("favorites");
        store.clear("queries");
        store.recommendation(ReaderStore.Query.HOME);
        File cacheRoot = new File(context.getFilesDir(), "book-cache");
        BookCache cache = BookCache.open(cacheRoot, new File(context.getCacheDir(), "pages"), 30);
        cache.clear(null, null);
        for (int id = 50; id < 70; id++) {
            ReaderStore.Book book = new ReaderStore.Book(String.valueOf(id), "回顶验收 " + id, java.util.Collections.emptyList());
            store.toggle(book);
            store.remember(new ReaderStore.Progress(book, 0, 8, 0));
            store.remember(new ReaderStore.Query("回顶历史 " + id, "all", "tf", "a"));
            cache.saveJson(book.id(), "index.json", new JSONObject().put("id", book.id()).put("title", book.title()),
                    book, cache.epoch());
        }
        ResultCache.open(new File(context.getCacheDir(), "result-pages")).clear();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject fixture = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE
                .replace("numbers = (1,) if page == 1 else range(2, 13)", "numbers = range(1, 13)")
                .replace("numbers = (1, 2) if chapter_id == '1' else (3,)", "numbers = range(1, 9)"), fixture.get("__dict__"));
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        Predicate<View> top = view -> view.getId() == R.id.scroll_to_top;
        try {
            await(() -> locate(activity, exact("离线验收样例 1")) != null, "cover list ready");
            verify(locate(activity, top) == null, "shortcut hidden at the top of discovery");
            runOnMainSync(() -> strip(activity).jump(6, 0));
            await(() -> locate(activity, top) != null, "discovery shortcut appears");
            verifyTopArrow(locate(activity, top), "discovery");
            await(() -> {
                View arrow = locate(activity, top);
                return arrow != null && arrow.getWidth() > 0 && displayedBitmap(activity, 6) != null;
            }, "arrow and cover have rendered");
            screenshot(activity, "qa-home-top-shortcut.png");
            click(activity, top, false);
            await(() -> new PageStrip.Viewport(-1, 0).equals(browseViewport(activity))
                    && locate(activity, top) == null, "discovery jumps to the header");
            click(activity, exact("离线验收样例 1"), true);
            await(() -> locate(activity, exact("目录")) != null, "reader opens");
            runOnMainSync(() -> strip(activity).jump(6, 0));
            await(() -> locate(activity, top) != null, "reader shortcut appears");
            verifyTopArrow(locate(activity, top), "reader");
            click(activity, top, false);
            await(() -> new PageStrip.Viewport(0, 0).equals(browseViewport(activity)), "reader jumps to page one");
            runOnMainSync(activity::onBackPressed);
            click(activity, view -> view.getId() == R.id.nav_library, false);
            verifyPanelTop(activity, "favorites");
            click(activity, exact("观看历史"), false);
            verifyPanelTop(activity, "reading history");
            click(activity, view -> view instanceof TextView text && "搜索历史".contentEquals(text.getText()), false);
            verifyPanelTop(activity, "search history");
            click(activity, view -> view.getId() == R.id.nav_settings, false);
            verifyPanelTop(activity, "settings");
            click(activity, exact("缓存管理"), true);
            await(() -> locate(activity, exact("回顶验收 50")) != null, "cache list ready");
            verifyPanelTop(activity, "cache manager");
            verify(locate(activity, view -> view.getId() == R.id.nav_back) != null, "cache title and back action restored");
        } finally { runOnMainSync(activity::finish); }
    }

    private void verifyPanelTop(MainActivity activity, String name) {
        Predicate<View> top = view -> view.getId() == R.id.scroll_to_top;
        verify(locate(activity, top) == null, name + ": hidden at start");
        runOnMainSync(() -> {
            View panel = find(activity.getWindow().getDecorView(), view -> view instanceof android.widget.ScrollView);
            if (panel != null) panel.scrollTo(0, 4000);
        });
        await(() -> locate(activity, top) != null, name + ": shortcut appears");
        verifyTopArrow(locate(activity, top), name);
        click(activity, top, false);
        await(() -> locate(activity, top) == null, name + ": shortcut hides at the top");
        View panel = locate(activity, view -> view instanceof android.widget.ScrollView);
        verify(panel != null && panel.getScrollY() == 0, name + ": scroll position reset");
    }

    private void verifyTopArrow(View control, String page) {
        verify(control instanceof android.widget.ImageButton arrow && arrow.getDrawable() != null
                && "回到顶部".contentEquals(arrow.getContentDescription()), page + ": accessible icon-only shortcut");
    }

    private void verifyScrollingHeader(Context context) throws Exception {
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.appearance(ReaderUi.Appearance.DARK);
        store.previews(true);
        store.columns(2);
        store.recommendation(ReaderStore.Query.HOME);
        ResultCache.open(new File(context.getCacheDir(), "result-pages")).clear();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject fixture = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE.replace("numbers = (1,) if page == 1 else range(2, 13)",
                "numbers = range(1, 19)"), fixture.get("__dict__"));
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        try {
            await(() -> locate(activity, exact("离线验收样例 1")) != null, "first cover under the header");
            PageStrip.Viewport top = browseViewport(activity);
            verify(top != null && top.position() == -1 && top.offset() == 0, "header is the first scroll item");
            screenshot(activity, "qa-home-with-tools.png");
            runOnMainSync(() -> strip(activity).smoothScrollBy(0, 1100));
            await(() -> {
                PageStrip.Viewport current = browseViewport(activity);
                return current != null && current.position() >= 0 && locate(activity, exact("月流")) == null;
            }, "cover scrolling removes the header");
            await(() -> {
                PageStrip.Viewport current = browseViewport(activity);
                return current != null && current.position() >= 0;
            }, "cover has a valid anchor");
            runOnMainSync(() -> strip(activity).stopScroll());
            PageStrip.Viewport covered = browseViewport(activity);
            await(() -> displayedBitmap(activity, covered.position() + 2) != null, "visible cover is decoded");
            screenshot(activity, "qa-home-covers.png");
            click(activity, view -> view.getId() == R.id.nav_library, false);
            runOnMainSync(activity::onBackPressed);
            await(() -> covered.equals(browseViewport(activity)), "library return restores cover anchor");
            click(activity, exact("离线验收样例 " + (covered.position() + 1)), true);
            await(() -> locate(activity, exact("目录")) != null, "reading opens from the scrolled viewport");
            runOnMainSync(activity::onBackPressed);
            await(() -> covered.equals(browseViewport(activity)), "reader return restores cover anchor");
            runOnMainSync(() -> strip(activity).smoothScrollBy(0, -1800));
            await(() -> top.equals(browseViewport(activity)), "reverse scrolling restores the header");
            runOnMainSync(() -> strip(activity).jump(6, 0));
            await(() -> {
                PageStrip.Viewport current = browseViewport(activity);
                return current != null && current.position() == 6;
            }, "move down before testing the tab shortcut");
            click(activity, view -> view.getId() == R.id.nav_discover, false);
            await(() -> top.equals(browseViewport(activity)) && locate(activity, exact("月流")) != null,
                    "selected discover tab restores search tools");
        } finally { runOnMainSync(activity::finish); }
    }

    private PageStrip.Viewport browseViewport(MainActivity activity) {
        AtomicReference<PageStrip.Viewport> current = new AtomicReference<>();
        runOnMainSync(() -> {
            PageStrip list = strip(activity);
            if (list != null) current.set(list.viewport());
        });
        return current.get();
    }

    private void verifyAppearance(Context context) throws Exception {
        ReaderStore store = new ReaderStore(context);
        context.getSharedPreferences("pagecurrent", Context.MODE_PRIVATE).edit().remove("appearance").commit();
        store.acceptNotice();
        store.recommendation(ReaderStore.Query.HOME);
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject fixture = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE, fixture.get("__dict__"));
        changeSystemTheme("no");
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        try {
            await(() -> currentPaper(activity) == 0xff161518, "dark by default in a light system");
            click(activity, view -> view.getId() == R.id.nav_settings, false);
            click(activity, exact("应用主题  ·  深色"), true);
            captureDialog(activity, "qa-appearance.png");
            selectDialogItem("浅色");
            await(() -> currentPaper(activity) == 0xfff7f3ee, "manual light appearance");
            changeSystemTheme("yes");
            await(() -> (activity.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    == android.content.res.Configuration.UI_MODE_NIGHT_YES, "system night configuration");
            verify(currentPaper(activity) == 0xfff7f3ee && store.appearance() == ReaderUi.Appearance.LIGHT,
                    "manual light unaffected by system dark mode");
            click(activity, exact("应用主题  ·  浅色"), true);
            selectDialogItem("跟随系统");
            await(() -> currentPaper(activity) == 0xff161518, "follow dark system");
            click(activity, view -> view.getId() == R.id.nav_library, false);
            click(activity, exact("观看历史"), false);
            typeFilter(activity, "筛选标题、标签或 JM ID", "保留筛选");
            changeSystemTheme("no");
            await(() -> currentPaper(activity) == 0xfff7f3ee, "follow light system in place");
            verify(locate(activity, view -> view instanceof EditText field
                    && "保留筛选".contentEquals(field.getText())) != null, "active shelf filter retained");
            screenshot(activity, "qa-light-library.png");
            runOnMainSync(activity::onBackPressed);
            verify(locate(activity, exact("应用主题  ·  跟随系统")) != null, "return stack retained");
            screenshot(activity, "qa-light-settings.png");
        } finally {
            runOnMainSync(activity::finish);
            store.appearance(ReaderUi.Appearance.DARK);
            changeSystemTheme("no");
        }
    }

    private int currentPaper(Activity activity) {
        java.util.concurrent.atomic.AtomicInteger current = new java.util.concurrent.atomic.AtomicInteger();
        runOnMainSync(() -> current.set(ReaderUi.palette(activity).paper()));
        return current.get();
    }

    private void changeSystemTheme(String mode) throws Exception {
        ParcelFileDescriptor result = getUiAutomation().executeShellCommand("cmd uimode night " + mode);
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(result)) {
            input.readAllBytes();
        }
    }

    private void verifyPresentation(Context context) throws Exception {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject fixture = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE, fixture.get("__dict__"));
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.clear("favorites");
        store.clear("reading");
        store.clear("offline");
        store.recommendation(ReaderStore.Query.HOME);
        store.previews(false);
        ResultCache.open(new File(context.getCacheDir(), "result-pages")).clear();
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        try {
            await(() -> locate(activity, exact("离线验收样例 1")) != null, "browse tiles visible beneath the masthead");
            verify(locate(activity, view -> view.getId() == R.id.nav_discover && view.isSelected()) != null,
                    "discover selection missing");
            screenshot(activity, "qa-large-discovery.png");
            Rect field = new Rect();
            runOnMainSync(() -> {
                View input = activity.findViewById(R.id.discover_input);
                if (input != null) input.getGlobalVisibleRect(field);
            });
            verify(!field.isEmpty(), "search field is visible");
            long touchTime = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(touchTime, touchTime, MotionEvent.ACTION_DOWN,
                    field.centerX(), field.centerY(), 0);
            MotionEvent up = MotionEvent.obtain(touchTime, touchTime + 30, MotionEvent.ACTION_UP,
                    field.centerX(), field.centerY(), 0);
            try { sendPointerSync(down); sendPointerSync(up); }
            finally { down.recycle(); up.recycle(); }
            await(() -> locate(activity, view -> view.getId() == R.id.discover_input
                    && view.hasFocus()) != null, "the tapped search field gains focus");
            SystemClock.sleep(700);
            sendStringSync("qa");
            await(() -> locate(activity, view -> view instanceof EditText input
                    && input.getId() == R.id.discover_input && "qa".contentEquals(input.getText())) != null,
                    "the search field accepts keyboard input after the window resizes");
            if (activity.getResources().getConfiguration().screenWidthDp < 600) {
                verify(locate(activity, exact("月流")) == null, "masthead hides while typing on a compact screen");
            }
            click(activity, view -> view.getId() == R.id.nav_library, false);
            verify(locate(activity, exact("还没有收藏")) != null
                    && locate(activity, view -> view.getId() == R.id.nav_library && view.isSelected()) != null,
                    "shelf layout or active navigation missing");
            screenshot(activity, "qa-large-library.png");
            click(activity, exact("去发现"), false);
            await(() -> locate(activity, exact("离线验收样例 1")) != null, "empty shelf can return to discovery");
            click(activity, view -> view.getId() == R.id.nav_settings, false);
            verify(locate(activity, exact("显示与阅读")) != null && locate(activity, exact("加载与存储")) != null
                    && locate(activity, view -> view instanceof android.widget.Switch
                    && "搜索首图".contentEquals(view.getContentDescription())) != null, "settings groups or cover switch missing");
            screenshot(activity, "qa-large-settings.png");
        } finally { runOnMainSync(activity::finish); }
    }

    private void verifyFilters(Context context) throws Exception {
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.clear("favorites");
        store.clear("reading");
        store.clear("offline");
        store.clear("queries");
        store.columns(1);
        store.previews(false);
        store.recommendation(ReaderStore.Query.HOME);
        ResultCache.open(new File(context.getCacheDir(), "result-pages")).clear();
        ReaderStore.Query legacy = ReaderStore.Query.read(new JSONObject().put("text", "旧记录").put("mode", "title"));
        verify(legacy.filters().equals(SearchFilters.NONE), "old search history requires no migration");
        store.remember(legacy);
        SearchFilters combined = new SearchFilters(java.util.Arrays.asList("晨光", "海岸"), true,
                java.util.Collections.singletonList("山"), "天", "夏", "夜", true, true);
        ReaderStore.Query saved = new ReaderStore.Query("夏", "all", "mv", "w", combined);
        store.remember(saved);
        verify(saved.equals(new ReaderStore(context).searches().get(0)), "all filter fields survive a store reload");
        store.forget(saved);
        ReaderStore.Book both = new ReaderStore.Book("31", "两项命中", java.util.Arrays.asList("晨光", "海岸"), "夏天");
        store.toggle(both);
        store.remember(new ReaderStore.Progress(new ReaderStore.Book("35", "已读", both.tags()), 1, 10, 0));
        verify(combined.hiddenIds(store).equals(new java.util.HashSet<>(java.util.Arrays.asList("31", "35"))),
                "shelf exclusions should combine favorites and reading history");
        store.clear("reading");
        store.toggle(new ReaderStore.Book("32", "单项命中", java.util.Collections.singletonList("海岸")));
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject module = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", """
                def search(keyword, mode, order, period, page):
                    one = dict(id='30', title='晨光单项', tags=['晨光'], author='初夏')
                    both = dict(id='31', title='两项命中', tags=['晨光', '海岸'], author='夏天')
                    two = dict(id='32', title='海岸单项', tags=['海岸'], author='秋天')
                    more = dict(id='33', title='下一页海岸', tags=['海岸'], author='冬天')
                    if not keyword:
                        return _json(dict(items=[both], next=0))
                    if keyword == '翻页':
                        sparse = dict(id='31', title='两项命中')
                        return _json(dict(items=[one if page < 3 else sparse], next=page+1 if page < 3 else 0))
                    assert mode == 'tag', (keyword, mode)
                    if keyword == '晨光':
                        assert page == 1
                        return _json(dict(items=[one,both], next=0))
                    assert keyword == '海岸'
                    two.pop('tags')
                    return _json(dict(items=[two,both] if page == 1 else [more], next=2 if page == 1 else 0))

                def album_index(album_id, refresh=False):
                    assert album_id == '31'
                    return _json(dict(book=dict(id=album_id, title='两项命中',
                                                tags=['晨光', '海岸'], author='夏天'),
                                      parts=['31']))
                """, module.get("__dict__"));
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        try {
            await(() -> locate(activity, exact("两项命中")) != null, "initial tagged card");
            selectDialogItem("晨光");
            await(() -> locate(activity, exact("晨光单项")) != null, "direct tag query");
            verify(store.searches().get(0).mode().equals("tag"), "tag scope was lost");
            click(activity, exact("筛选"), false);
            selectDialogItem("海岸");
            selectDialogItem("应用");
            await(() -> locate(activity, exact("海岸单项")) != null, "second tag contributes independent matches");
            ReaderStore.Query any = store.searches().get(0);
            verify(!any.filters().all() && any.filters().include().equals(both.tags()), "any-tag history");
            screenshot(activity, "qa-filter-union.png");
            click(activity, view -> view instanceof TextView text && text.getText().toString().startsWith("继续加载"), false);
            await(() -> locate(activity, exact("已显示全部结果")) != null, "only second tag has another page");
            runOnMainSync(() -> {
                PageStrip list = (PageStrip) find(activity.getWindow().getDecorView(), view -> view instanceof PageStrip);
                verify(list.getAdapter().getItemCount() == 5, "union should have four unique IDs and one full-width header");
            });
            click(activity, exact("已筛选"), false);
            selectDialogItem("全部含有");
            captureDialog(activity, "qa-filter-dialog.png");
            selectDialogItem("应用");
            await(() -> locate(activity, exact("两项命中")) != null && locate(activity, exact("晨光单项")) == null,
                    "all-tag intersection");
            ReaderStore.Query all = store.searches().get(0);
            verify(all.filters().all() && all.filters().include().equals(both.tags()), "all-tag history");
            typeFilter(activity, "名称/标签/ID", "翻页");
            click(activity, exact("搜索"), false);
            await(() -> locate(activity, exact("两项命中")) != null, "filtered pages hydrate missing tags and advance to a match");
            verify(store.searches().get(0).filters().equals(all.filters()), "keyword and filters preserved");
            click(activity, exact("历史"), false);
            captureDialog(activity, "qa-filter-history.png");
            selectDialogItem(any.label());
            await(() -> locate(activity, exact("海岸单项")) != null, "history restores multiple filters");
            verify(store.searches().size() == 5 && store.searches().get(0).equals(any), "replay updates recency");
            click(activity, exact("已筛选"), false);
            selectDialogItem("重置");
            await(() -> locate(activity, exact("推荐")) != null, "reset to ranking");
            click(activity, view -> view.getId() == R.id.nav_library, false);
            click(activity, exact("筛选"), false);
            selectDialogItem("海岸");
            selectDialogItem("晨光");
            selectDialogItem("全部含有");
            selectDialogItem("应用");
            await(() -> locate(activity, exact("两项命中")) != null && locate(activity, exact("单项命中")) == null,
                    "local shelf intersection");
            click(activity, exact("海岸"), false);
            await(() -> locate(activity, exact("海岸单项")) != null, "tag opens search from library");
            click(activity, exact("历史"), false);
            selectDialogItem("×");
            await(() -> store.searches().size() == 5, "remove one history item");
            selectDialogItem("清空");
            selectDialogItem("确认");
            await(() -> store.searches().isEmpty(), "clear query history");
            verify(store.favorites().size() == 2, "clearing history should preserve favorites");
            selectDialogItem("关闭");
            runOnMainSync(activity::onBackPressed);
            await(() -> locate(activity, exact("我的书架")) != null && locate(activity, exact("已筛选")) != null,
                    "back from a tag search restores the originating filtered shelf");
            click(activity, view -> view.getId() == R.id.nav_settings, false);
            AtomicReference<Integer> settingsOffset = new AtomicReference<>(0);
            runOnMainSync(() -> {
                View root = activity.getWindow().getDecorView();
                android.widget.ScrollView settings = (android.widget.ScrollView) find(root,
                        view -> view instanceof android.widget.ScrollView);
                View cache = find(settings, exact("缓存管理"));
                Rect bounds = new Rect();
                cache.getDrawingRect(bounds);
                settings.offsetDescendantRectToMyCoords(cache, bounds);
                settings.scrollTo(0, Math.max(0, bounds.top - 80));
                settingsOffset.set(settings.getScrollY());
                verify(settingsOffset.get() > 0, "settings should be scrolled before leaving");
            });
            click(activity, exact("缓存管理"), true);
            await(() -> locate(activity, view -> view.getId() == R.id.nav_back) != null, "cache back control");
            click(activity, view -> view.getId() == R.id.nav_back, false);
            await(() -> locate(activity, view -> view instanceof android.widget.ScrollView scroll
                            && scroll.getScrollY() == settingsOffset.get()) != null,
                    "cache back restores the exact settings scroll offset");
            runOnMainSync(activity::onBackPressed);
            await(() -> locate(activity, exact("我的书架")) != null, "system back restores the preceding tab");
        } finally { runOnMainSync(activity::finish); }
    }

    private void verifyStoragePressure(Context context) throws Exception {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject fixture = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE, fixture.get("__dict__"));
        AtomicLong available = new AtomicLong(Long.MAX_VALUE);
        ReaderRepository repository = new ReaderRepository(context, 3, 2, 30, new StorageSpace(available::get));
        ReaderRepository reopened = new ReaderRepository(context, 3, 2, 30);
        var disk = Executors.newSingleThreadExecutor();
        ReaderStore store = new ReaderStore(context);
        store.clear("offline");
        ReaderStore.Book book = new ReaderStore.Book("41", "空间测试", java.util.Collections.emptyList());
        OfflineDownloads downloads = new OfflineDownloads(repository, store, disk, () -> {});
        ReaderRepository.Media coverPage = new ReaderRepository.Media("a-41", book.id(), "https://example.test/1", 1);
        File root = new File(context.getFilesDir(), "book-cache");
        File written = new File(root, "41/PAGES/a-41.png");
        repository.cache.clear("41", null);
        repository.cache.clear("42", null);
        try {
            AtomicReference<File> page = new AtomicReference<>();
            runOnMainSync(() -> repository.image(coverPage, 1, (file, error) -> page.set(file)));
            await(() -> page.get() != null, "store initial cached page");
            available.set(0);
            page.set(null);
            runOnMainSync(() -> repository.image(coverPage, 1, (file, error) -> page.set(file)));
            await(() -> page.get() != null, "existing cache remains readable at low storage");
            runOnMainSync(() -> {
                downloads.active(true);
                downloads.set(book, ReaderStore.OfflineStatus.QUEUED);
            });
            await(() -> offlineStatus(store) == ReaderStore.OfflineStatus.LOW_SPACE, "low-storage queue pauses");
            verify(written.isFile() && fixture.get("body_calls").toInt() == 1, "low space discarded existing page or contacted image origin");
            verify(!repository.inspectOffline("41").complete(), "low storage incorrectly reported a complete book");
            try (RandomAccessFile corrupted = new RandomAccessFile(written, "rw")) {
                corrupted.seek(64);
                int value = corrupted.readUnsignedByte();
                corrupted.seek(64);
                corrupted.writeByte(value ^ 0xff);
            }
            available.set(Long.MAX_VALUE);
            runOnMainSync(() -> downloads.set(book, ReaderStore.OfflineStatus.QUEUED));
            await(() -> offlineStatus(store) == ReaderStore.OfflineStatus.READY, "retry fills missing pages and repairs corrupt PNG");
            verify(repository.inspectOffline("41").complete() && fixture.get("body_calls").toInt() == 4,
                    "resume did not replace only the missing and damaged pages");

            long revision = repository.cache.epoch();
            File blocked = repository.cache.temporary(".png");
            File unrelated = repository.cache.temporary(".png");
            try {
                reopened.cache.clear("41", BookCache.Kind.PAGES);
                try {
                    repository.cache.commit("41", BookCache.Kind.PAGES, "a-41.png", blocked, book, revision);
                    throw new AssertionError("old activity wrote after the book was cleared");
                } catch (java.io.IOException expected) {
                    verify(!written.exists(), "removed page returned");
                }
                verify(repository.cache.commit("42", BookCache.Kind.COVER, "c-42.png", unrelated, null, revision).isFile(),
                        "a different book's write was rejected by a targeted clear");
            } finally {
                blocked.delete();
                unrelated.delete();
            }
            long listRevision = repository.resultCache.generation();
            reopened.resultCache.clear();
            repository.resultCache.write("old activity", "{}", listRevision);
            verify(repository.resultCache.read("old activity") == null, "old activity rewrote cleared search results");
        } finally {
            repository.cache.clear("41", null);
            repository.cache.clear("42", null);
            runOnMainSync(() -> { downloads.close(); repository.close(); reopened.close(); });
            disk.shutdown();
        }
    }

    private static ReaderStore.OfflineStatus offlineStatus(ReaderStore store) {
        return store.offline().stream().filter(item -> item.book().id().equals("41")).findFirst()
                .map(ReaderStore.Offline::status).orElse(null);
    }

    private void verifyRapidSwitches(Context context) throws Exception {
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject fixture = python.getModule("jm_bridge");
        python.getBuiltins().callAttr("exec", FIXTURE + """

                from threading import Event
                old_search_waiting = Event()
                old_search_returning = Event()
                release_old_search = Event()
                pdf_waiting = Event()
                release_pdf = Event()
                page_two_offline = False

                def search(keyword, mode, order, period, page):
                    if keyword == 'slow-result':
                        old_search_waiting.set()
                        assert release_old_search.wait(20)
                        old_search_returning.set()
                        return _json(dict(items=[dict(id='53', title='旧请求')], next=0))
                    if page == 2 and page_two_offline:
                        raise OSError('offline test')
                    if page == 2:
                        return _json(dict(items=[dict(id='54', title='缓存的第二页')], next=0))
                    return _json(dict(items=[dict(id='51', title='作品甲'), dict(id='52', title='作品乙')], next=0))

                def album_index(album_id, refresh=False):
                    return _json(dict(book=dict(id=album_id, title='作品甲' if album_id == '51' else '作品乙'),
                                      author='QA', parts=[album_id]))

                def pages_for_chapter(chapter_id):
                    numbers = (1, 2) if chapter_id == '51' else (1,)
                    pages = [dict(key=f'p-{chapter_id}-{n}', url=f'https://example.test/{chapter_id}/{n}',
                                  scramble=1) for n in numbers]
                    return _json(dict(title='正文', pages=pages))

                def fetch_image(url, target):
                    if url.endswith('51/2'):
                        pdf_waiting.set()
                        assert release_pdf.wait(20)
                    Image.new('RGB', (420, 2300), '#de2119' if '/51/' in url else '#221deb').save(target, format='PNG')
                """, fixture.get("__dict__"));
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.clear("offline");
        store.clear("reading");
        store.recommendation(ReaderStore.Query.HOME);
        store.previews(false);
        store.readerAhead(0);
        store.workers(3);
        store.autoWorkers(2);
        BookCache cache = new BookCache(new File(context.getFilesDir(), "book-cache"),
                new File(context.getCacheDir(), "pages"), 30);
        cache.clear("51", null);
        cache.clear("52", null);
        new ResultCache(new File(context.getCacheDir(), "result-pages")).clear();
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(intent);
        Uri document = null;
        try {
            typeFilter(activity, "名称/标签/ID", "slow-result");
            click(activity, exact("搜索"), false);
            await(() -> fixture.get("old_search_waiting").callAttr("is_set").toBoolean(), "older search occupied a worker");
            typeFilter(activity, "名称/标签/ID", "new-result");
            click(activity, exact("搜索"), false);
            await(() -> locate(activity, exact("作品甲")) != null, "latest search rendered while old search was blocked");
            fixture.get("release_old_search").callAttr("set");
            await(() -> fixture.get("old_search_returning").callAttr("is_set").toBoolean(), "older search returned");
            waitForIdleSync();
            verify(locate(activity, exact("旧请求")) == null, "older search replaced current results");

            ContentValues metadata = new ContentValues();
            metadata.put(MediaStore.Downloads.DISPLAY_NAME, "TPC-switches.pdf");
            metadata.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
            document = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, metadata);
            verify(document != null, "no test document URI");
            Uri output = document;
            IntentFilter filter = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
            filter.addCategory(Intent.CATEGORY_OPENABLE);
            filter.addDataType("application/pdf");
            ActivityMonitor picker = addMonitor(filter, new ActivityResult(Activity.RESULT_OK,
                    new Intent().setData(output)), true);
            click(activity, exact("作品甲"), true);
            await(() -> displayedBitmap(activity, 0) != null, "first book image displayed");
            click(activity, exact("保存 PDF"), false);
            await(() -> fixture.get("pdf_waiting").callAttr("is_set").toBoolean(), "first PDF waiting on an unpublished page");
            click(activity, view -> view.getId() == R.id.nav_back, false);
            click(activity, exact("作品乙"), true);
            await(() -> {
                Bitmap bitmap = displayedBitmap(activity, 0);
                return bitmap != null && (bitmap.getPixel(0, 0) & 255) > 150;
            }, "only the second book's artwork is displayed");
            fixture.get("release_pdf").callAttr("set");
            await(() -> locate(activity, exact("上次 PDF")) != null, "prior export ready after switching books");
            verify(picker.getHits() == 0, "prior PDF unexpectedly opened the picker for a different book");
            click(activity, exact("上次 PDF"), false);
            selectDialogItem("生成当前作品");
            await(() -> validPdf(context, output, 1, false), "only the second book's PDF was saved");
            verify(picker.getHits() == 1, "unexpected number of save prompts");
        } finally {
            fixture.get("release_old_search").callAttr("set");
            fixture.get("release_pdf").callAttr("set");
            runOnMainSync(activity::finish);
            if (document != null) context.getContentResolver().delete(document, null, null);
        }
        verifySecondPageOffline(context, fixture);
    }

    private void verifySecondPageOffline(Context context, PyObject fixture) {
        ReaderRepository repository = new ReaderRepository(context, 2, 1, 30);
        try {
            ReaderStore.Query query = new ReaderStore.Query("test-page-2", "all", "tf", "a");
            AtomicReference<String> book = new AtomicReference<>();
            Runnable pageTwo = () -> repository.search(query, 2, java.util.Collections.emptyList(), false, null,
                    (value, error) -> { if (error == null) book.set(value.items().get(0).id()); });
            runOnMainSync(pageTwo);
            await(() -> "54".equals(book.get()), "store second page");
            fixture.put("page_two_offline", true);
            book.set(null);
            runOnMainSync(pageTwo);
            await(() -> "54".equals(book.get()), "browse second page without network");
        } finally {
            runOnMainSync(repository::close);
        }
    }

    private void verifyResilience(Context context) throws Exception {
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.previews(false);
        store.recommendation(ReaderStore.Query.HOME);
        store.readerAhead(0);
        File cacheRoot = new File(context.getFilesDir(), "book-cache");
        File last = new File(cacheRoot, "1/PAGES/p-104-1.png");
        if (!Python.isStarted()) Python.start(new AndroidPlatform(context));
        Python python = Python.getInstance();
        PyObject bridge = python.getModule("jm_bridge");
        Intent intent = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (scenario.equals("reopened")) {
            python.getBuiltins().callAttr("exec", """
                    def unavailable(*args):
                        raise AssertionError('Unexpected network attempt')
                    search = album_index = pages_for_chapter = fetch_image = unavailable
                    """, bridge.get("__dict__"));
            verify(store.offline().stream().anyMatch(item -> item.status() == ReaderStore.OfflineStatus.READY),
                    "offline task lost after process restart");
            MainActivity reopened = (MainActivity) startActivitySync(intent);
            try {
                click(reopened, view -> view.getId() == R.id.nav_library, false);
                click(reopened, exact("离线"), false);
                await(() -> locate(reopened, exact("可离线阅读 · 4 页")) != null, "verified offline book after force-stop");
                typeFilter(reopened, "筛选标题、标签或 JM ID", "does not exist");
                verify(locate(reopened, exact("没有匹配记录")) != null, "offline shelf filter");
                typeFilter(reopened, "筛选标题、标签或 JM ID", "JM 1 QA");
                click(reopened, exact("离线验收样例 1"), true);
                await(() -> firstPage(reopened) == 2 && displayedBitmap(reopened, 2) != null
                        && Math.abs(fraction(reopened) - .42f) < .035f, "chapter and in-page offset after process restart");
                verify(last.isFile(), "idle expiry removed explicitly saved offline data");
                click(reopened, view -> view.getId() == R.id.nav_back, false);
                click(reopened, view -> view.getId() == R.id.nav_discover, false);
                click(reopened, exact("继续阅读 · 离线验收样例 1"), false);
                await(() -> firstPage(reopened) == 2 && Math.abs(fraction(reopened) - .42f) < .035f,
                        "home continue reading");
                click(reopened, exact("QA"), false);
                await(() -> locate(reopened, exact("标签")) != null, "tag search opened from reader");
                runOnMainSync(reopened::onBackPressed);
                await(() -> firstPage(reopened) == 2 && Math.abs(fraction(reopened) - .42f) < .035f,
                        "back to the original page from metadata search");
            } finally { runOnMainSync(reopened::finish); }
            return;
        }
        store.clear("offline");
        store.clear("reading");
        new BookCache(cacheRoot, new File(context.getCacheDir(), "pages"), 30).clear(null, null);
        new ResultCache(new File(context.getCacheDir(), "result-pages")).clear();
        python.getBuiltins().callAttr("exec", FIXTURE + """

                gap = True
                def album_index(album_id, refresh=False):
                    return _json(dict(book=dict(id=album_id, title='离线验收样例 1', tags=['QA']),
                                      author='QA', parts=['101', '102', '103', '104']))

                def pages_for_chapter(chapter_id):
                    pages = [] if chapter_id == '102' and gap else [
                        dict(key=f'p-{chapter_id}-1', url=f'https://example.test/{chapter_id}', scramble=1)]
                    return _json(dict(title=f'章节 {chapter_id}', pages=pages))

                def fetch_image(url, target):
                    if url.endswith('104'):
                        time.sleep(1.3)
                    Image.new('RGB', (420, 2800), '#373b61').save(target, format='PNG')
                """, bridge.get("__dict__"));
        MainActivity opened = (MainActivity) startActivitySync(intent);
        try {
            click(opened, exact("离线验收样例 1"), true);
            await(() -> locate(opened, exact("1 章加载失败 · 可继续阅读，点此重试")) != null, "empty middle chapter");
            click(opened, exact("保存 PDF"), false);
            verify(locate(opened, exact("保存 PDF")) != null, "PDF starts with a missing chapter");
            click(opened, exact("目录"), false);
            selectDialogItem("章节 103  ·  第 2 页");
            await(() -> displayedBitmap(opened, 1) != null, "read chapter after failed chapter");
            runOnMainSync(() -> strip(opened).jumpFraction(1, .42f));
            await(() -> Math.abs(fraction(opened) - .42f) < .035f, "fixture scroll inside tall page");
            await(() -> {
                ReaderStore.Progress saved = store.progress("1");
                return saved != null && saved.chapterId().equals("103") && Math.abs(saved.fraction() - .42f) < .035f;
            }, "persist stable chapter and fractional location");
            bridge.put("gap", false);
            click(opened, exact("1 章加载失败 · 可继续阅读，点此重试"), false);
            await(() -> firstPage(opened) == 2 && Math.abs(fraction(opened) - .42f) < .035f,
                    "chapter inserted before anchor without moving the reading location");
            File middle = new File(cacheRoot, "1/PAGES/p-103-1.png");
            try (FileOutputStream damaged = new FileOutputStream(middle)) { damaged.write(new byte[]{1, 2, 3}); }
            click(opened, view -> "离线下载与管理".contentEquals(
                    view.getContentDescription() == null ? "" : view.getContentDescription()), false);
            selectDialogItem("下载离线版");
            await(() -> store.offline().stream().anyMatch(item -> item.status() == ReaderStore.OfflineStatus.QUEUED),
                    "persist requested offline task");
        } finally { runOnMainSync(opened::finish); }
        MainActivity resumed = (MainActivity) startActivitySync(intent);
        try {
            click(resumed, view -> view.getId() == R.id.nav_library, false);
            click(resumed, exact("离线"), false);
            await(() -> locate(resumed, exact("可离线阅读 · 4 页")) != null, "offline download resumed after reopening");
            verify(last.isFile() && new File(cacheRoot, "1/PAGES/p-103-1.png").length() > 3, "offline run repaired corrupt cache");
            verify(last.setLastModified(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(31)), "age pinned image");
        } finally { runOnMainSync(resumed::finish); }
    }

    private int firstPage(MainActivity activity) {
        int[] page = {-1};
        runOnMainSync(() -> { PageStrip rail = strip(activity); if (rail != null) page[0] = rail.first(); });
        return page[0];
    }

    private float fraction(MainActivity activity) {
        float[] fraction = {-1};
        runOnMainSync(() -> { PageStrip rail = strip(activity); if (rail != null) fraction[0] = rail.pageFraction(); });
        return fraction[0];
    }

    private void verifyRewindUsesDecodedImage(MainActivity activity, int later) throws Exception {
        await(() -> displayedBitmap(activity, 0) != null, "initial item decoded");
        Bitmap original = displayedBitmap(activity, 0);
        runOnMainSync(() -> {
            PageStrip list = strip(activity);
            verify(list.getAdapter().getItemCount() > later,
                    "rewind destination is missing from " + list.getAdapter().getItemCount() + " items");
            list.jump(later, 0);
        });
        try {
            await(() -> displayedBitmap(activity, 0) == null && displayedBitmap(activity, later) != null,
                    "scroll away and decode later item");
        } catch (AssertionError failure) {
            screenshot(activity, "qa-rewind-failure.png");
            AtomicReference<String> viewport = new AtomicReference<>();
            runOnMainSync(() -> {
                PageStrip list = strip(activity);
                viewport.set(list.first() + "–" + list.last() + " of " + list.getAdapter().getItemCount()
                        + ", height " + list.getHeight() + ", scroll range " + list.computeVerticalScrollRange());
            });
            throw new AssertionError("Rewind test at item " + later + ", viewport " + viewport.get()
                    + ", original attached " + (displayedBitmap(activity, 0) != null)
                    + ", destination decoded " + (displayedBitmap(activity, later) != null), failure);
        }
        runOnMainSync(() -> strip(activity).jump(0, 0));
        await(() -> displayedBitmap(activity, 0) != null, "original item back on screen");
        verify(displayedBitmap(activity, 0) == original, "reverse scroll decoded the old image again");
    }

    private Bitmap displayedBitmap(MainActivity activity, int position) {
        AtomicReference<Bitmap> result = new AtomicReference<>();
        runOnMainSync(() -> {
            PageStrip list = strip(activity);
            if (list == null) return;
            View tile = list.tileView(position);
            if (tile != null) {
                View art = find(tile, view -> view instanceof ImageView image && image.getDrawable() instanceof BitmapDrawable);
                if (art instanceof ImageView image && image.getDrawable() instanceof BitmapDrawable drawable) {
                    result.set(drawable.getBitmap());
                }
            }
        });
        return result.get();
    }

    private PageStrip strip(MainActivity activity) {
        return (PageStrip) find(activity.getWindow().getDecorView(), view -> view instanceof PageStrip);
    }

    private void verifyCachedResults(Context context, Python python, PyObject module) throws Exception {
        File directory = new File(context.getCacheDir(), "result-pages");
        ResultCache cache = new ResultCache(directory);
        ReaderStore.Query query = new ReaderStore.Query("CACHE-TEST", "all", "tf", "a");
        String key = "[\"CACHE-TEST\",\"all\",\"tf\",\"a\",\"\"]";
        cache.write(key, "{\"items\":[{\"id\":\"31\",\"title\":\"disk\"}],\"next\":0}", cache.generation());
        File stored = new File(directory, UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)) + ".json");
        verify(stored.setLastModified(System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(5)), "age search result cache");
        python.getBuiltins().callAttr("exec", """
                from threading import Event
                allow_search = Event()
                requests = 0
                def search(*args):
                    global requests
                    requests += 1
                    assert allow_search.wait(10)
                    return _json(dict(items=[dict(id='32', title='fresh')], next=0))
                """, module.get("__dict__"));
        ReaderRepository repository = new ReaderRepository(context, 2, 1, 30);
        try {
            AtomicReference<String> snapshot = new AtomicReference<>();
            AtomicReference<String> current = new AtomicReference<>();
            runOnMainSync(() -> repository.search(query, 1, java.util.Collections.emptyList(), false,
                    value -> snapshot.set(value.items().get(0).id()),
                    (value, error) -> { if (error == null) current.set(value.items().get(0).id()); }));
            await(() -> "31".equals(snapshot.get()), "old search results displayed before network returned");
            verify(current.get() == null, "network response unexpectedly finished");
            module.get("allow_search").callAttr("set");
            await(() -> "32".equals(current.get()), "background refresh replaces search results");
            current.set(null);
            runOnMainSync(() -> repository.search(query, 1, java.util.Collections.emptyList(), false, null,
                    (value, error) -> { if (error == null) current.set(value.items().get(0).id()); }));
            await(() -> "32".equals(current.get()), "fresh cache used directly");
            verify(module.get("requests").toInt() == 1, "fresh query hit the network again");
        } finally {
            module.get("allow_search").callAttr("set");
            runOnMainSync(repository::close);
        }
    }
    private void verifyLive(Context context) throws Exception {
        verify(liveAlbum.matches("[0-9]+") && livePages >= 2 && livePages <= 20, "invalid live test sample");
        boolean behaviorOnly = scenario.equals("behavior-live");
        if (proxyPort > 0) {
            Python.start(new AndroidPlatform(context));
            PyObject variables = Python.getInstance().getModule("os").get("environ");
            variables.callAttr("__setitem__", "HTTPS_PROXY", "http://127.0.0.1:" + proxyPort);
        }
        ReaderStore store = new ReaderStore(context);
        store.acceptNotice();
        store.previews(!behaviorOnly);
        store.previewRows(0);
        store.columns(1);
        store.readerAhead(behaviorOnly ? 0 : -1);
        store.recommendation(ReaderStore.Query.HOME);
        store.learnRecommendations(true);
        store.clearRecommendationActivity();
        store.clear("favorites");
        store.clear("offline");
        new ResultCache(new File(context.getCacheDir(), "result-pages")).clear();
        File root = new File(context.getFilesDir(), "book-cache");
        BookCache disk = new BookCache(root, new File(context.getCacheDir(), "pages"), 30);
        disk.clear(null, null);
        Intent launch = new Intent(Intent.ACTION_MAIN).setClassName(context, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        MainActivity activity = (MainActivity) startActivitySync(launch);
        Uri document = null;
        try {
            await(() -> firstResult(activity) != null, 420, "live likes recommendation list");
            if (!behaviorOnly) {
                await(() -> !disk.list().isEmpty(), 420, "live likes recommendation first preview");
                for (BookCache.Entry entry : disk.list()) {
                    verify(entry.count(BookCache.Kind.CONTENTS) == 0 && entry.count(BookCache.Kind.PAGES) == 0,
                            "recommendation stored chapter or body");
                }
            }
            click(activity, exact("最多点赞"), false);
            selectDialogItem("最新发布");
            await(() -> firstResult(activity) != null && locate(activity, exact("最新发布")) != null,
                    750, "live latest recommendations");
            click(activity, exact("全部时间"), false);
            selectDialogItem("本周");
            await(() -> firstResult(activity) != null && locate(activity, exact("最多浏览")) != null && locate(activity, exact("本周")) != null,
                    750, "live weekly views");
            typeFilter(activity, "名称/标签/ID", liveAlbum);
            click(activity, exact("全站"), false);
            selectDialogItem("JM ID");
            click(activity, exact("搜索"), false);
            await(() -> firstResult(activity) != null
                            && (behaviorOnly || new File(root, liveAlbum + "/COVER/c-" + liveAlbum + ".png").isFile()),
                    750, "live ID result");
            verify(!new File(root, liveAlbum + "/PAGES").exists(), "ID browsing downloaded body images");
            runOnMainSync(() -> verify(firstResultNow(activity).performClick(), "open result"));
            if (behaviorOnly) {
                JSONObject interaction = new JSONArray(store.recommendationActivity()).getJSONObject(0);
                verify(interaction.getString("id").equals(liveAlbum) && interaction.getLong("opened") > 0,
                        "opening the real result should record the click");
                await(() -> locate(activity, exact("目录已就绪 · 点此缓存全册")) != null, 550, "real catalogue ready");
                verifyLiveRecommendations(activity, false);
                verify(store.favorites().isEmpty(), "the personalized list should work without favorites");
                return;
            }
            await(() -> locate(activity, exact("全册已缓存 · 点击漫画可隐藏工具栏")) != null,
                    1800, "fully cached real album");
            click(activity, view -> "切换收藏".contentEquals(view.getContentDescription() == null ? "" : view.getContentDescription()), false);
            verify(store.favorite(liveAlbum) && store.progress(liveAlbum) != null, "live library entry missing");
            verify(store.searches().stream().anyMatch(item -> item.text().equals(liveAlbum)), "live search entry missing");
            click(activity, exact("目录"), false);
            selectDialogItem("关闭");

            ContentValues metadata = new ContentValues();
            metadata.put(MediaStore.Downloads.DISPLAY_NAME, "TPC-live-test.pdf");
            metadata.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
            document = context.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, metadata);
            verify(document != null, "no live test destination");
            Uri destination = document;
            IntentFilter filter = new IntentFilter(Intent.ACTION_CREATE_DOCUMENT);
            filter.addCategory(Intent.CATEGORY_OPENABLE);
            filter.addDataType("application/pdf");
            addMonitor(filter, new ActivityResult(Activity.RESULT_OK, new Intent().setData(destination)), true);
            click(activity, exact("保存 PDF"), false);
            await(() -> validPdf(context, destination, livePages, false), 1200, "real pages PDF validated");
            verifyLiveRecommendations(activity, true);
        } finally {
            runOnMainSync(activity::finish);
            if (document != null) context.getContentResolver().delete(document, null, null);
            disk.clear(null, null);
        }
    }

    private void verifyLiveRecommendations(MainActivity activity, boolean loadedCover) {
        runOnMainSync(() -> {
            PageStrip pages = (PageStrip) find(activity.getWindow().getDecorView(), view -> view instanceof PageStrip);
            pages.jump(livePages, 0);
        });
        await(() -> locate(activity, view -> view instanceof ImageView image
                && image.getContentDescription() != null
                && image.getContentDescription().toString().startsWith("首图 · JM ")
                && !("首图 · JM " + liveAlbum).contentEquals(image.getContentDescription())
                && (!loadedCover || image.getDrawable() instanceof BitmapDrawable)) != null, 400, "live related card");

        click(activity, view -> view.getId() == R.id.nav_back, false);
        typeFilter(activity, "名称/标签/ID", "");
        click(activity, exact("搜索"), false);
        click(activity, exact("最多浏览"), false);
        selectDialogItem("为你推荐");
        await(() -> firstResult(activity) != null && locate(activity, exact("随阅读与收藏更新")) != null,
                400, "live personalized home recommendations");
    }

    private View firstResult(MainActivity activity) {
        AtomicReference<View> found = new AtomicReference<>();
        runOnMainSync(() -> found.set(firstResultNow(activity)));
        return found.get();
    }

    private View firstResultNow(MainActivity activity) {
        View discovered = find(activity.getWindow().getDecorView(), view -> view instanceof PageStrip);
        return discovered instanceof PageStrip list ? list.tileView(0) : null;
    }

    private void selectDialogItem(String text) {
        await(() -> {
            AccessibilityNodeInfo window = getUiAutomation().getRootInActiveWindow();
            if (window == null) return false;
            for (AccessibilityNodeInfo item : window.findAccessibilityNodeInfosByText(text)) {
                if (!text.contentEquals(item.getText() == null ? "" : item.getText())) continue;
                Rect bounds = new Rect();
                item.getBoundsInScreen(bounds);
                if (bounds.isEmpty()) continue;
                long now = SystemClock.uptimeMillis();
                MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, bounds.centerX(), bounds.centerY(), 0);
                MotionEvent up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, bounds.centerX(), bounds.centerY(), 0);
                try { sendPointerSync(down); sendPointerSync(up); } finally { down.recycle(); up.recycle(); }
                waitForIdleSync();
                return true;
            }
            return false;
        }, "dialog choice " + text);
    }

    private void verifyLauncherIcon(Context context) throws Exception {
        Drawable icon = context.getDrawable(R.mipmap.ic_launcher);
        verify(icon != null, "launcher icon missing");
        if (Build.VERSION.SDK_INT >= 26) verify(icon instanceof AdaptiveIconDrawable, "expected adaptive launcher icon");
        if (Build.VERSION.SDK_INT >= 33 && icon instanceof AdaptiveIconDrawable adaptive) {
            verify(adaptive.getMonochrome() != null, "themed launcher layer missing");
        }
        Bitmap bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        try {
            icon.setBounds(0, 0, 192, 192);
            icon.draw(new Canvas(bitmap));
            verify((bitmap.getPixel(96, 96) >>> 24) == 255, "launcher background missing");
            try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), "qa-launcher.png"))) {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
            }
        } finally { bitmap.recycle(); }
    }

    private void verifyAutoLimit(Context context, File cacheRoot, Python python, PyObject module) {
        python.getBuiltins().callAttr("exec", """
                from threading import Event
                allow_release = Event()
                first_started = Event()
                second_started = Event()
                def fetch_preview(album_id, target):
                    if album_id == '90':
                        first_started.set()
                        assert allow_release.wait(30)
                    if album_id == '91':
                        second_started.set()
                    _draw(1, target)
                    return _json(dict(url=f'https://example.test/cover/{album_id}', scramble=1))
                """, module.get("__dict__"));
        ReaderRepository repository = new ReaderRepository(context, 3, 1, 30);
        try {
            runOnMainSync(() -> repository.image(ReaderRepository.Media.preview("90"), 4, (file, error) -> {}));
            await(() -> module.get("first_started").callAttr("is_set").toBoolean(), "first background request");
            runOnMainSync(() -> {
                repository.image(ReaderRepository.Media.preview("91"), 4, (file, error) -> {});
                repository.image(ReaderRepository.Media.preview("92"), 1, (file, error) -> {});
            });
            await(() -> new File(cacheRoot, "92/COVER/c-92.png").isFile(), "foreground slot available");
            verify(!module.get("second_started").callAttr("is_set").toBoolean(), "background limit exceeded");
            module.get("allow_release").callAttr("set");
            await(() -> new File(cacheRoot, "91/COVER/c-91.png").isFile(), "queued background request progresses");
        } finally {
            module.get("allow_release").callAttr("set");
            runOnMainSync(repository::close);
        }
    }

    private void verifyParallelStages(Context context, File cacheRoot, Python python, PyObject module) {
        python.getBuiltins().callAttr("exec", """
                from threading import Event
                release_decoders = Event()
                decoding_started = Event()
                transferred = 0
                def fetch_image(url, target):
                    global transferred
                    _draw(1, target)
                    transferred += 1
                def decode_image(source, url, scramble, target):
                    decoding_started.set()
                    assert release_decoders.wait(12)
                    copyfile(source, target)
                """, module.get("__dict__"));
        ReaderRepository repository = new ReaderRepository(context, 1, 1, 30);
        try {
            runOnMainSync(() -> {
                for (int index = 1; index <= 8; index++) {
                    ReaderRepository.Media media = new ReaderRepository.Media("p-99-" + index, "99",
                            "https://example.test/media/photos/99/" + index + ".png", 1);
                    repository.image(media, 1, (file, error) -> {});
                }
            });
            await(() -> module.get("decoding_started").callAttr("is_set").toBoolean(), "first decode starts");
            await(() -> module.get("transferred").toInt() >= 2, "second download completes during first decode even with one network slot");
            await(() -> module.get("transferred").toInt() == 4, "bounded pipeline fills");
            SystemClock.sleep(250);
            verify(module.get("transferred").toInt() == 4, "downloads stop when decode backlog is full");
            module.get("release_decoders").callAttr("set");
            await(() -> new File(cacheRoot, "99/PAGES/p-99-8.png").isFile(), "remaining downloads resume and decode");
        } finally {
            module.get("release_decoders").callAttr("set");
            runOnMainSync(repository::close);
        }
    }

    private void typeFilter(Activity activity, String hint, String text) {
        runOnMainSync(() -> {
            View view = find(activity.getWindow().getDecorView(), item -> item instanceof EditText edit
                    && hint.contentEquals(edit.getHint()));
            verify(view != null, "missing filter");
            ((EditText) view).setText(text);
        });
    }

    private boolean validPdf(Context context, Uri uri) {
        return validPdf(context, uri, 3, true);
    }

    private boolean validPdf(Context context, Uri uri, int pageCount, boolean checkColor) {
        try (ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(uri, "r")) {
            if (file == null || file.getStatSize() < 2000) return false;
            try (PdfRenderer renderer = new PdfRenderer(ParcelFileDescriptor.dup(file.getFileDescriptor()))) {
                if (renderer.getPageCount() != pageCount) return false;
                for (int index = 0; index < renderer.getPageCount(); index++) {
                    try (PdfRenderer.Page page = renderer.openPage(index)) {
                        Bitmap bitmap = Bitmap.createBitmap(96, 132, Bitmap.Config.ARGB_8888);
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        int pixel = bitmap.getPixel(48, 20);
                        bitmap.recycle();
                        if (checkColor && ((pixel >> 16) & 255) < 120) return false;
                    }
                }
                return true;
            }
        } catch (Exception unavailable) { return false; }
    }

    private PyObject locals(Python python, File converted) {
        PyObject locals = python.getBuiltins().callAttr("dict");
        locals.callAttr("__setitem__", "_test_path", converted.getAbsolutePath());
        return locals;
    }

    private void captureDialog(Activity activity, String name) throws Exception {
        if (Build.VERSION.SDK_INT < 29) return;
        await(() -> {
            java.util.concurrent.atomic.AtomicBoolean shown = new java.util.concurrent.atomic.AtomicBoolean();
            runOnMainSync(() -> {
                for (View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    if (window != activity.getWindow().getDecorView() && window.hasWindowFocus()
                            && window.getHeight() > 0) shown.set(true);
                }
            });
            return shown.get();
        }, "dialog ready for " + name);
        screenshot(activity, name, true);
    }

    private void screenshot(Activity activity, String name) throws Exception {
        screenshot(activity, name, false);
    }

    private void screenshot(Activity activity, String name, boolean dialog) throws Exception {
        AtomicReference<Bitmap> captured = new AtomicReference<>();
        runOnMainSync(() -> {
            View content = activity.findViewById(android.R.id.content);
            if (dialog && Build.VERSION.SDK_INT >= 29) {
                for (View window : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    if (window.hasWindowFocus()) content = window;
                }
            }
            if (content.getWidth() == 0 || content.getHeight() == 0) return;
            Bitmap image = Bitmap.createBitmap(content.getWidth(), content.getHeight(), Bitmap.Config.ARGB_8888);
            content.draw(new Canvas(image));
            captured.set(image);
        });
        Bitmap image = captured.get();
        if (image != null) saveScreenshot(activity, name, image);
    }

    private void saveScreenshot(Activity activity, String name, Bitmap image) throws Exception {
        File outputDir = activity.getExternalFilesDir("qa");
        if (outputDir == null) outputDir = activity.getCacheDir();
        try (FileOutputStream output = new FileOutputStream(new File(outputDir, name))) {
            image.compress(Bitmap.CompressFormat.PNG, 100, output);
        } finally { image.recycle(); }
    }

    private void click(Activity activity, Predicate<View> predicate, boolean parent) {
        java.util.concurrent.atomic.AtomicBoolean clicked = new java.util.concurrent.atomic.AtomicBoolean();
        runOnMainSync(() -> {
            View view = find(activity.getWindow().getDecorView(), predicate);
            if (view != null && parent) view = (View) view.getParent();
            clicked.set(view != null && view.performClick());
        });
        verify(clicked.get(), "could not click " + (predicate instanceof TextMatch match ? match.value() : "custom target"));
    }

    private View locate(Activity activity, Predicate<View> predicate) {
        AtomicReference<View> found = new AtomicReference<>();
        runOnMainSync(() -> found.set(find(activity.getWindow().getDecorView(), predicate)));
        return found.get();
    }

    private View find(View view, Predicate<View> predicate) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (predicate.test(view)) return view;
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                View match = find(group.getChildAt(index), predicate);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static Predicate<View> exact(String text) {
        return new TextMatch(text);
    }

    private record TextMatch(String value) implements Predicate<View> {
        @Override public boolean test(View view) {
            return view instanceof TextView label && value.contentEquals(label.getText());
        }
    }

    private static void await(java.util.function.BooleanSupplier done, String action) {
        await(done, 160, action);
    }

    private static void await(java.util.function.BooleanSupplier done, int steps, String action) {
        for (int attempt = 0; attempt < steps; attempt++) {
            if (done.getAsBoolean()) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Timed out: " + action);
    }

    private static void verify(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
