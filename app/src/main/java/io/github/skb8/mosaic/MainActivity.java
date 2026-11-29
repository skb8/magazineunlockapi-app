package io.github.skb8.mosaic;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Toast;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int PICK_PHOTO_DESTINATION = 10;
    private int BG;
    private int TEXT;
    private int SECONDARY;
    private int GREEN;
    private int CHIP;
    private int selectedText;
    private boolean nightMode;
    private static final int DARK = 0xff101411;
    private static final int DARK_BUTTON = 0xff2a322c;
    private static final int WHITE = 0xfff8f9f4;

    private final MagazineApi api = new MagazineApi();
    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final WallpaperCatalog catalog = new WallpaperCatalog(api);
    private final ExecutorService downloads = Executors.newSingleThreadExecutor();
    private ImageStore imageStore;
    private ImageLoader images;
    private final List<WallpaperCatalog.Wallpaper> feed = new ArrayList<>();
    private final Set<String> feedIds = new HashSet<>();
    private final Map<String, MagazineApi.Collection> recommendations = new LinkedHashMap<>();
    private WallpaperCatalog.Cursor feedCursor = WallpaperCatalog.Cursor.START;
    private int feedIndex;
    private int emptyBatches;
    private boolean feedLoading;
    private boolean advanceWhenReady;
    private boolean mixed;
    private boolean categorized;
    private boolean detailFromFeed;
    private boolean downloading;
    private String pendingDocument;
    private final List<MagazineApi.Category> categories = new ArrayList<>();
    private final List<MagazineApi.Collection> collections = new ArrayList<>();
    private final List<MagazineApi.Photo> photos = new ArrayList<>();
    private final Set<String> shownCollections = new HashSet<>();

    private FrameLayout root;
    private LinearLayout home;
    private LinearLayout detail;
    private LinearLayout viewer;
    private LinearLayout chipRow;
    private LinearLayout tabs;
    private HorizontalScrollView categoriesScroller;
    private LinearLayout relatedPanel;
    private LinearLayout relatedContent;
    private TextView relatedButton;
    private GridView homeGrid;
    private GridView detailGrid;
    private FrameLayout homeContent;
    private FrameLayout detailContent;
    private FrameLayout photoContent;
    private LinearLayout homeNotice;
    private LinearLayout detailNotice;
    private LinearLayout photoNotice;
    private TextView photoIndexLabel;
    private TextView photoTitle;
    private TextView detailCount;
    private Icon previous;
    private Icon next;
    private Icon download;
    private PhotoView photoView;
    private GridAdapter catalogAdapter;
    private GridAdapter photoAdapter;
    private MagazineApi.Collection current;
    private int activeCategory = MagazineApi.FEATURED;
    private int catalogVersion;
    private int detailVersion;
    private int photoVersion;
    private int nextPage = 1;
    private int photoIndex;
    private boolean more;
    private boolean pageInFlight;
    private boolean pageError;
    private boolean categoryError;
    private boolean closed;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        BG = getColor(R.color.catalog_background);
        TEXT = getColor(R.color.catalog_text);
        SECONDARY = getColor(R.color.catalog_secondary);
        GREEN = getColor(R.color.catalog_accent);
        CHIP = getColor(R.color.catalog_chip);
        selectedText = getColor(R.color.catalog_selected_text);
        nightMode = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        imageStore = new ImageStore(this);
        images = new ImageLoader(imageStore);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
        }
        root = new FrameLayout(this);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        if (state != null) {
            activeCategory = state.getInt("category", MagazineApi.FEATURED);
            categorized = state.getBoolean("categorized");
            feedIndex = state.getInt("feedIndex");
            detailFromFeed = state.getBoolean("detailFromFeed");
            pendingDocument = state.getString("pendingDocument");
        }
        buildHome();
        show(home);
        loadCategories();
        reloadCatalog();
        if (state != null && state.getString("collectionId") != null) {
            openCollection(new MagazineApi.Collection(state.getString("collectionId"),
                    state.getString("collectionTitle", ""), state.getString("collectionText", ""),
                    state.getString("collectionCover", ""), state.getInt("collectionCount")), state.getInt("photo", -1));
        } else if (state != null && state.getBoolean("mixed")) {
            openMixedViewer();
        }
        loadFeed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("category", activeCategory);
        state.putBoolean("categorized", categorized);
        state.putBoolean("mixed", mixed);
        state.putInt("feedIndex", feedIndex);
        state.putBoolean("detailFromFeed", detailFromFeed);
        state.putString("pendingDocument", pendingDocument);
        if (current != null) {
            state.putString("collectionId", current.id());
            state.putString("collectionTitle", current.title());
            state.putString("collectionText", current.description());
            state.putInt("collectionCount", current.count());
            state.putString("collectionCover", current.cover());
            state.putInt("photo", viewer == null ? -1 : photoIndex);
        }
    }

    @Override public void onBackPressed() {
        goBack();
    }

    @Override protected void onDestroy() {
        closed = true;
        images.close();
        network.shutdownNow();
        catalog.close();
        downloads.shutdown();
        super.onDestroy();
    }

    private void buildHome() {
        home = vertical();
        LinearLayout top = row();
        top.setPadding(dp(20), dp(14), dp(16), dp(9));
        LinearLayout name = vertical();
        name.addView(text(getString(R.string.app_name), 38, TEXT, true));
        top.addView(name, weighted());
        top.addView(icon("refresh", R.string.refresh, false, () -> {
            catalog.clearFeatured();
            loadCategories();
            reloadCatalog();
        }), size(48, 48));
        home.addView(top, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView nav = new HorizontalScrollView(this);
        nav.setHorizontalScrollBarEnabled(false);
        tabs = row();
        tabs.setPadding(dp(16), dp(4), dp(16), dp(8));
        nav.addView(tabs);
        home.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        renderTabs();

        categoriesScroller = new HorizontalScrollView(this);
        categoriesScroller.setHorizontalScrollBarEnabled(false);
        chipRow = row();
        chipRow.setPadding(dp(16), 0, dp(16), dp(8));
        categoriesScroller.addView(chipRow);
        home.addView(categoriesScroller, new LinearLayout.LayoutParams(-1, -2));
        renderCategories();

        homeContent = new FrameLayout(this);
        homeGrid = grid();
        catalogAdapter = new GridAdapter(false);
        homeGrid.setAdapter(catalogAdapter);
        homeGrid.setOnItemClickListener((parent, view, position, item) ->
                openCollection(collections.get(position), -1));
        homeGrid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {}

            @Override public void onScroll(AbsListView view, int start, int visible, int total) {
                if (home.getVisibility() == View.VISIBLE && visible > 0 && total > 0
                        && start + visible >= total - 5 && more && !pageError) loadPage();
            }
        });
        homeContent.addView(homeGrid, fill());
        home.addView(homeContent, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(home, fill());
    }

    private void renderTabs() {
        tabs.removeAllViews();
        addTab(R.string.lockscreen, false, this::openMixedViewer);
        addTab(R.string.recommended, !categorized, () -> changeSection(false));
        addTab(R.string.wallpapers, categorized, () -> changeSection(true));
    }

    private void addTab(int label, boolean selected, Runnable action) {
        TextView tab = pill(getString(label), selected, action);
        tab.setPadding(dp(11), 0, dp(11), 0);
        var params = new LinearLayout.LayoutParams(-2, dp(46));
        params.setMarginEnd(dp(5));
        tabs.addView(tab, params);
    }

    private void changeSection(boolean showCategories) {
        if (categorized == showCategories) return;
        categorized = showCategories;
        renderTabs();
        renderCategories();
        reloadCatalog();
    }

    private void loadCategories() {
        categoryError = false;
        fetch(api::categories, result -> {
            categoryError = result == null;
            if (result != null) {
                categories.clear();
                categories.addAll(result);
            }
            renderCategories();
        });
    }

    private void renderCategories() {
        chipRow.removeAllViews();
        categoriesScroller.setVisibility(categorized ? View.VISIBLE : View.GONE);
        addChip(MagazineApi.FEATURED, getString(R.string.all_categories));
        for (var category : categories) {
            if (category.id() != MagazineApi.FEATURED) {
                addChip(category.id(), categoryLabel(category));
            }
        }
        if (categoryError) {
            TextView retry = pill(getString(R.string.category_error), false, this::loadCategories);
            retry.setContentDescription(getString(R.string.category_error) + ". " + getString(R.string.retry));
            chipRow.addView(retry, new LinearLayout.LayoutParams(-2, dp(44)));
        }
    }

    private void addChip(int id, String name) {
        TextView chip = pill(name, activeCategory == id, () -> {
            if (activeCategory == id) return;
            activeCategory = id;
            renderCategories();
            reloadCatalog();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(44));
        params.setMarginEnd(dp(8));
        chipRow.addView(chip, params);
    }

    private String categoryLabel(MagazineApi.Category category) {
        return switch (category.id()) {
            case 2 -> "Искусство";
            case 3 -> "Текст";
            case 4 -> "Идеи";
            case 5 -> "Цвет";
            case 6 -> "Пейзажи";
            case 7 -> "Город";
            case 8 -> "Люди";
            case 9 -> "Животные";
            case 10 -> "Жизнь";
            case 11 -> "Аниме";
            case 12 -> "Игры";
            case 13 -> "Техника";
            case 14 -> "Спорт";
            case 15 -> "Милое";
            default -> category.name();
        };
    }

    private void reloadCatalog() {
        catalogVersion++;
        nextPage = 1;
        pageInFlight = false;
        pageError = false;
        more = true;
        collections.clear();
        shownCollections.clear();
        catalogAdapter.notifyDataSetChanged();
        homeGrid.setSelection(0);
        loadPage();
    }

    private void loadPage() {
        if (pageInFlight || !more) return;
        pageInFlight = true;
        pageError = false;
        int requestedCategory = categorized ? activeCategory : MagazineApi.FEATURED;
        int page = nextPage;
        int version = catalogVersion;
        setHomeNotice(collections.isEmpty()
                ? notice(homeContent, R.string.loading, true, null, false, false) : null);
        fetch(() -> requestedCategory == MagazineApi.FEATURED ? catalog.featured(page)
                : api.collections(requestedCategory, page), result -> {
            if (version != catalogVersion) return;
            pageInFlight = false;
            if (result == null) {
                pageError = true;
                boolean bottom = !collections.isEmpty();
                setHomeNotice(notice(homeContent, bottom ? R.string.next_page_error : R.string.load_error,
                        false, this::loadPage, false, bottom));
                return;
            }
            if (requestedCategory == MagazineApi.FEATURED) rememberRecommendations(result.items());
            int before = collections.size();
            for (var collection : result.items()) {
                if (shownCollections.add(collection.id())) collections.add(collection);
            }
            more = result.more() && collections.size() != before;
            for (int i = before; i < Math.min(before + 6, collections.size()); i++) {
                images.prefetch(collections.get(i).cover());
            }
            nextPage++;
            catalogAdapter.notifyDataSetChanged();
            setHomeNotice(collections.isEmpty()
                    ? notice(homeContent, R.string.empty_collections, false, null, false, false) : null);
        });
    }

    private void setHomeNotice(LinearLayout nextNotice) {
        if (homeNotice != null) homeContent.removeView(homeNotice);
        homeNotice = nextNotice;
    }

    private void openCollection(MagazineApi.Collection collection, int restoredIndex) {
        current = collection;
        photos.clear();
        detail = vertical();
        LinearLayout toolbar = row();
        toolbar.setPadding(dp(12), dp(4), dp(12), 0);
        toolbar.addView(icon("back", R.string.back, false, this::goBack), size(48, 48));
        toolbar.addView(text(getString(R.string.featured_heading), 15, SECONDARY, true));
        detail.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout header = vertical();
        header.setPadding(dp(20), dp(1), dp(20), dp(12));
        TextView title = text(titleOf(collection), 29, TEXT, true);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title);
        if (!collection.description().isEmpty()) {
            TextView description = text(collection.description(), 14, SECONDARY, false);
            description.setMaxLines(2);
            description.setEllipsize(TextUtils.TruncateAt.END);
            description.setPadding(0, dp(5), 0, 0);
            header.addView(description);
        }
        detailCount = text("", 14, GREEN, true);
        detailCount.setPadding(0, dp(8), 0, 0);
        setDetailCount(collection.count());
        header.addView(detailCount);
        detail.addView(header, new LinearLayout.LayoutParams(-1, -2));

        detailContent = new FrameLayout(this);
        detailGrid = grid();
        photoAdapter = new GridAdapter(true);
        detailGrid.setAdapter(photoAdapter);
        detailGrid.setOnItemClickListener((parent, view, position, item) -> openViewer(position));
        detailContent.addView(detailGrid, fill());
        detail.addView(detailContent, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(detail, fill());
        show(detail);
        loadPhotos(restoredIndex);
    }

    private void setDetailCount(int count) {
        detailCount.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        detailCount.setText(getResources().getQuantityString(R.plurals.photo_count, count, count));
    }

    private void loadPhotos(int restoredIndex) {
        if (detailNotice != null) detailContent.removeView(detailNotice);
        detailNotice = notice(detailContent, R.string.loading, true, null, false, false);
        int version = ++detailVersion;
        String collectionId = current.id();
        String ratio = aspect();
        fetch(() -> catalog.photos(collectionId, ratio), result -> {
            if (version != detailVersion) return;
            detailContent.removeView(detailNotice);
            if (result == null) {
                detailNotice = notice(detailContent, R.string.photos_error, false,
                        () -> loadPhotos(restoredIndex), false, false);
                return;
            }
            photos.clear();
            photos.addAll(result);
            for (int i = 0; i < Math.min(photos.size(), 3); i++) images.prefetch(photos.get(i).full());
            photoAdapter.notifyDataSetChanged();
            setDetailCount(photos.size());
            detailNotice = photos.isEmpty()
                    ? notice(detailContent, R.string.empty_photos, false, null, false, false) : null;
            if (restoredIndex >= 0 && !photos.isEmpty()) openViewer(Math.min(restoredIndex, photos.size() - 1));
        });
    }

    private String aspect() {
        var metrics = getResources().getDisplayMetrics();
        float ratio = (float) Math.max(metrics.widthPixels, metrics.heightPixels)
                / Math.max(1, Math.min(metrics.widthPixels, metrics.heightPixels));
        return ratio < 1.89f ? "16:9" : ratio < 2.10f ? "18:9" : "20:9";
    }

    private void openViewer(int index) {
        mixed = false;
        buildViewer();
        renderPhoto(index);
    }

    private void openMixedViewer() {
        mixed = true;
        buildViewer();
        if (feed.isEmpty()) {
            showViewerMessage(feedCursor == null ? R.string.feed_empty : R.string.loading, null);
            loadFeed();
        } else {
            renderPhoto(Math.min(feedIndex, feed.size() - 1));
        }
    }

    private void buildViewer() {
        viewer = vertical();
        LinearLayout toolbar = row();
        toolbar.setPadding(dp(12), dp(6), dp(12), dp(4));
        toolbar.addView(icon("back", R.string.back, true, this::goBack), size(48, 48));
        photoIndexLabel = text("", 15, WHITE, true);
        photoIndexLabel.setGravity(Gravity.CENTER);
        toolbar.addView(photoIndexLabel, weighted());
        download = icon("download", R.string.download, true, this::downloadCurrent);
        toolbar.addView(download, size(48, 48));
        viewer.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

        photoContent = new FrameLayout(this);
        photoView = new PhotoView(this, this::browse, this::showRelated);
        photoContent.addView(photoView, fill());
        viewer.addView(photoContent, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bottom = row();
        bottom.setPadding(dp(12), dp(8), dp(12), 0);
        previous = icon("back", R.string.previous, true, () -> browse(-1));
        bottom.addView(previous, size(48, 48));
        photoTitle = text("", 16, WHITE, true);
        photoTitle.setGravity(Gravity.CENTER);
        photoTitle.setMaxLines(2);
        photoTitle.setEllipsize(TextUtils.TruncateAt.END);
        photoTitle.setPadding(dp(10), 0, dp(10), 0);
        bottom.addView(photoTitle, weighted());
        next = icon("next", R.string.next, true, () -> browse(1));
        bottom.addView(next, size(48, 48));
        viewer.addView(bottom, new LinearLayout.LayoutParams(-1, -2));

        relatedButton = text(getString(R.string.related), 13, WHITE, true);
        relatedButton.setGravity(Gravity.CENTER);
        relatedButton.setOnClickListener(view -> showRelated());
        viewer.addView(relatedButton, new LinearLayout.LayoutParams(-1, dp(48)));
        root.addView(viewer, fill());
        show(viewer);
    }

    private int viewerSize() { return mixed ? feed.size() : photos.size(); }

    private int viewerIndex() { return mixed ? feedIndex : photoIndex; }

    private MagazineApi.Photo photoAt(int index) {
        return mixed ? feed.get(index).photo() : photos.get(index);
    }

    private void browse(int direction) {
        if (viewer == null || relatedPanel != null || viewerSize() == 0) return;
        int target = viewerIndex() + direction;
        if (target >= 0 && target < viewerSize()) {
            renderPhoto(target);
        } else if (mixed && direction > 0 && feedCursor != null) {
            advanceWhenReady = true;
            if (emptyBatches >= 3) emptyBatches = 0;
            loadFeed();
        }
    }

    private void renderPhoto(int index) {
        if (mixed) feedIndex = index;
        else photoIndex = index;
        int version = ++photoVersion;
        var photo = photoAt(index);
        String title = photo.title().isEmpty() ? getString(R.string.photo, index + 1) : photo.title();
        photoTitle.setText(title);
        photoView.setContentDescription(title);
        positionViewer();
        relatedButton.setEnabled(true);
        setIconEnabled(download, !downloading && pendingDocument == null);
        photoView.show(null);
        showViewerMessage(R.string.loading, null);
        images.load(photo.full(), 1280, bitmap -> {
            if (version != photoVersion) return;
            if (bitmap == null && !photo.preview().equals(photo.full())) {
                images.load(photo.preview(), 1280, preview -> showPhoto(version, preview));
            } else {
                showPhoto(version, bitmap);
            }
        });
        for (int offset : new int[]{1, -1, 2}) {
            int adjacent = index + offset;
            if (adjacent >= 0 && adjacent < viewerSize()) images.prefetch(photoAt(adjacent).full());
        }
        if (mixed && viewerSize() - index <= 6) loadFeed();
    }

    private void positionViewer() {
        int index = viewerIndex();
        photoIndexLabel.setText(getString(R.string.photo_position, index + 1, viewerSize()));
        setIconEnabled(previous, index > 0);
        setIconEnabled(next, index + 1 < viewerSize() || mixed && feedCursor != null);
    }

    private void showViewerMessage(int status, Runnable retry) {
        if (photoNotice != null) photoContent.removeView(photoNotice);
        photoNotice = notice(photoContent, status, status == R.string.loading, retry, true, false);
        if (viewerSize() == 0) {
            setIconEnabled(previous, false);
            setIconEnabled(next, false);
            setIconEnabled(download, false);
            relatedButton.setEnabled(false);
        }
    }

    private void showPhoto(int version, android.graphics.Bitmap bitmap) {
        if (version != photoVersion) return;
        photoContent.removeView(photoNotice);
        photoNotice = null;
        if (bitmap == null) {
            showViewerMessage(R.string.photo_error, () -> renderPhoto(viewerIndex()));
        } else {
            photoView.show(bitmap);
        }
    }

    private void loadFeed() {
        if (feedLoading || feedCursor == null || emptyBatches >= 3) return;
        feedLoading = true;
        var cursor = feedCursor;
        String ratio = aspect();
        fetch(() -> catalog.batch(cursor, ratio), result -> {
            feedLoading = false;
            if (result == null) {
                if (mixed && viewer != null && feed.isEmpty()) {
                    showViewerMessage(R.string.feed_error, this::retryFeed);
                } else if (advanceWhenReady) {
                    Toast.makeText(this, R.string.feed_error, Toast.LENGTH_SHORT).show();
                }
                advanceWhenReady = false;
                return;
            }
            feedCursor = result.next();
            rememberRecommendations(result.collections());
            int before = feed.size();
            for (var entry : result.wallpapers()) {
                if (feedIds.add(entry.photo().id())) feed.add(entry);
            }
            if (feed.size() == before) {
                emptyBatches++;
                if (feedCursor != null && emptyBatches < 3) {
                    loadFeed();
                } else if (mixed && viewer != null && feed.isEmpty()) {
                    showViewerMessage(R.string.feed_empty, feedCursor == null ? null : this::retryFeed);
                } else if (mixed && viewer != null) {
                    positionViewer();
                }
                return;
            }
            emptyBatches = 0;
            for (int i = before; i < Math.min(before + 2, feed.size()); i++) {
                images.prefetch(feed.get(i).photo().full());
            }
            if (mixed && viewer != null) {
                if (before == 0) renderPhoto(Math.min(feedIndex, feed.size() - 1));
                else if (advanceWhenReady && relatedPanel == null) renderPhoto(Math.min(feedIndex + 1, feed.size() - 1));
                else positionViewer();
            }
            advanceWhenReady = false;
        });
    }

    private void retryFeed() {
        emptyBatches = 0;
        showViewerMessage(R.string.loading, null);
        loadFeed();
    }

    private void rememberRecommendations(List<MagazineApi.Collection> items) {
        for (var item : items) {
            if (recommendations.size() >= 40) break;
            recommendations.putIfAbsent(item.id(), item);
        }
        if (relatedPanel != null) renderRelated();
    }

    private void showRelated() {
        if (viewer == null || viewerSize() == 0 || relatedPanel != null) return;
        relatedPanel = vertical();
        relatedPanel.setBackgroundColor(BG);
        relatedPanel.setClickable(true);
        var toolbar = row();
        toolbar.setPadding(dp(12), dp(6), dp(16), dp(6));
        toolbar.addView(icon("back", R.string.back, false, this::goBack), size(48, 48));
        TextView title = text(getString(R.string.related), 19, TEXT, true);
        title.setPadding(dp(12), 0, 0, 0);
        toolbar.addView(title, weighted());
        relatedPanel.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));
        var scroll = new ScrollView(this);
        relatedContent = vertical();
        relatedContent.setPadding(dp(16), 0, dp(16), dp(16));
        scroll.addView(relatedContent);
        relatedPanel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(relatedPanel, fill());
        show(relatedPanel);
        renderRelated();
    }

    private void renderRelated() {
        var album = mixed ? feed.get(feedIndex).collection() : current;
        relatedContent.removeAllViews();
        relatedHeading(R.string.current_collection);
        relatedCard(album);

        relatedHeading(R.string.recommended);
        Map<String, MagazineApi.Collection> nearby = new LinkedHashMap<>();
        if (categorized && !mixed) {
            for (var item : collections) nearby.putIfAbsent(item.id(), item);
        }
        for (var item : recommendations.values()) nearby.putIfAbsent(item.id(), item);
        nearby.remove(album.id());
        int shown = 0;
        for (var candidate : nearby.values()) {
            relatedCard(candidate);
            if (++shown == 8) break;
        }
        if (shown == 0) relatedContent.addView(text(getString(R.string.related_empty), 14, SECONDARY, false));
    }

    private void relatedHeading(int title) {
        TextView label = text(getString(title), 15, GREEN, true);
        label.setPadding(0, dp(18), 0, dp(8));
        relatedContent.addView(label);
    }

    private void relatedCard(MagazineApi.Collection collection) {
        var card = row();
        card.setBackground(ripple(CHIP, 16));
        card.setPadding(dp(8), dp(8), dp(12), dp(8));
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(round(getColor(R.color.catalog_placeholder), 12));
        cover.setClipToOutline(true);
        card.addView(cover, size(56, 64));
        images.loadInto(collection.cover(), 480, cover);
        TextView caption = text(titleOf(collection), 16, TEXT, true);
        caption.setPadding(dp(12), 0, 0, 0);
        caption.setMaxLines(2);
        caption.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(caption, weighted());
        card.setOnClickListener(view -> openRelatedCollection(collection));
        var layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(8);
        relatedContent.addView(card, layout);
    }

    private void openRelatedCollection(MagazineApi.Collection collection) {
        boolean fromFeed = mixed || detailFromFeed;
        closeRelated();
        closeViewer();
        if (current != null && current.id().equals(collection.id())) {
            show(detail);
            return;
        }
        closeDetail();
        detailFromFeed = fromFeed;
        openCollection(collection, -1);
    }

    private void downloadCurrent() {
        if (viewer == null || viewerSize() == 0 || downloading || pendingDocument != null) return;
        var photo = photoAt(viewerIndex());
        var file = WallpaperDownload.info(photo);
        if (Build.VERSION.SDK_INT >= 29) {
            savePhoto(photo.full(), bytes -> WallpaperDownload.toGallery(getContentResolver(), file, bytes));
        } else {
            pendingDocument = photo.full();
            setIconEnabled(download, false);
            Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType(file.mime());
            picker.putExtra(Intent.EXTRA_TITLE, file.name());
            try {
                startActivityForResult(picker, PICK_PHOTO_DESTINATION);
            } catch (ActivityNotFoundException error) {
                pendingDocument = null;
                setIconEnabled(download, true);
                Toast.makeText(this, R.string.download_error, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_PHOTO_DESTINATION) return;
        String url = pendingDocument;
        pendingDocument = null;
        Uri destination = data == null ? null : data.getData();
        if (result == RESULT_OK && destination != null && url != null) {
            savePhoto(url, bytes -> WallpaperDownload.write(getContentResolver(), destination, bytes));
        } else if (viewer != null) {
            setIconEnabled(download, viewerSize() > 0);
        }
    }

    private void savePhoto(String url, DownloadTarget target) {
        downloading = true;
        if (viewer != null) setIconEnabled(download, false);
        Toast.makeText(this, R.string.downloading, Toast.LENGTH_SHORT).show();
        downloads.execute(() -> {
            int message = R.string.downloaded;
            try {
                target.write(imageStore.bytes(url));
            } catch (IOException | RuntimeException error) {
                message = R.string.download_error;
            }
            int result = message;
            runOnUiThread(() -> {
                if (closed) return;
                downloading = false;
                if (viewer != null) setIconEnabled(download, viewerSize() > 0);
                Toast.makeText(this, result, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private interface DownloadTarget { void write(byte[] bytes) throws IOException; }

    private void setIconEnabled(Icon icon, boolean enabled) {
        icon.setEnabled(enabled);
        icon.setAlpha(enabled ? 1f : 0.35f);
    }

    private void closeRelated() {
        if (relatedPanel == null) return;
        root.removeView(relatedPanel);
        relatedPanel = null;
        relatedContent = null;
    }

    private void closeViewer() {
        if (viewer == null) return;
        photoVersion++;
        root.removeView(viewer);
        viewer = null;
        photoNotice = null;
        mixed = false;
        advanceWhenReady = false;
    }

    private void closeDetail() {
        if (detail == null) return;
        detailVersion++;
        root.removeView(detail);
        detail = null;
        detailNotice = null;
        current = null;
        detailFromFeed = false;
    }

    private void goBack() {
        if (relatedPanel != null) {
            closeRelated();
            show(viewer);
        } else if (viewer != null) {
            closeViewer();
            show(detail == null ? home : detail);
        } else if (detail != null) {
            boolean restoreFeed = detailFromFeed;
            closeDetail();
            if (restoreFeed) openMixedViewer();
            else show(home);
        } else {
            finish();
        }
    }

    private void show(LinearLayout screen) {
        home.setVisibility(screen == home ? View.VISIBLE : View.GONE);
        if (detail != null) detail.setVisibility(screen == detail ? View.VISIBLE : View.GONE);
        if (viewer != null) viewer.setVisibility(screen == viewer ? View.VISIBLE : View.GONE);
        boolean dark = viewer != null && screen == viewer;
        root.setBackgroundColor(dark ? DARK : BG);
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (!dark && !nightMode) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(flags);
        root.requestApplyInsets();
    }

    private <T> void fetch(Callable<T> task, Consumer<T> callback) {
        network.execute(() -> {
            T result;
            try {
                result = task.call();
            } catch (Exception ignored) {
                result = null;
            }
            T value = result;
            runOnUiThread(() -> {
                if (!closed) callback.accept(value);
            });
        });
    }

    private String titleOf(MagazineApi.Collection item) {
        return item.title().isEmpty() ? getString(R.string.collection) : item.title();
    }

    private GridView grid() {
        GridView grid = new GridView(this);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(dp(132));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(dp(10));
        grid.setVerticalSpacing(dp(10));
        grid.setClipToPadding(false);
        grid.setPadding(dp(16), dp(4), dp(16), dp(20));
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setVerticalScrollBarEnabled(false);
        return grid;
    }

    private LinearLayout notice(FrameLayout parent, int string, boolean loading, Runnable retry,
                                boolean dark, boolean bottom) {
        LinearLayout panel = vertical();
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(18), dp(12), dp(18), dp(12));
        if (bottom) panel.setBackground(round(BG, 16));
        if (loading) {
            ProgressBar progress = new ProgressBar(this);
            progress.setIndeterminateTintList(ColorStateList.valueOf(dark ? WHITE : GREEN));
            panel.addView(progress, size(28, 28));
        }
        TextView label = text(getString(string), 15, dark ? WHITE : SECONDARY, false);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(7), 0, dp(retry == null ? 0 : 8));
        panel.addView(label, new LinearLayout.LayoutParams(-1, -2));
        if (retry != null) panel.addView(pill(getString(R.string.retry), true, retry),
                new LinearLayout.LayoutParams(-2, dp(44)));
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -2,
                bottom ? Gravity.BOTTOM : Gravity.CENTER);
        params.setMargins(dp(22), 0, dp(22), bottom ? dp(10) : 0);
        parent.addView(panel, params);
        return panel;
    }

    private LinearLayout vertical() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(this);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(sp);
        view.setFontFeatureSettings("kern");
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private TextView pill(String label, boolean selected, Runnable action) {
        TextView button = text(label, 14, selected ? selectedText : GREEN, true);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(15), 0, dp(15), 0);
        button.setBackground(ripple(selected ? GREEN : CHIP, 24));
        button.setSelected(selected);
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private Icon icon(String glyph, int description, boolean dark, Runnable action) {
        Icon icon = new Icon(glyph, dark ? WHITE : GREEN);
        icon.setContentDescription(getString(description));
        icon.setBackground(ripple(dark ? DARK_BUTTON : CHIP, 24));
        icon.setOnClickListener(view -> action.run());
        return icon;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x278eac98), round(color, radius),
                round(Color.WHITE, radius));
    }

    private int dp(float amount) {
        return Math.round(amount * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(dp(width), dp(height));
    }

    private static LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, -2, 1);
    }

    private static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(-1, -1);
    }

    private final class GridAdapter extends BaseAdapter {
        private final boolean photoGrid;

        GridAdapter(boolean photoGrid) {
            this.photoGrid = photoGrid;
        }

        @Override public int getCount() {
            return photoGrid ? photos.size() : collections.size();
        }

        @Override public Object getItem(int index) {
            return photoGrid ? photos.get(index) : collections.get(index);
        }

        @Override public long getItemId(int index) {
            return index;
        }

        @Override public View getView(int index, View recycled, ViewGroup parent) {
            Card card = recycled instanceof Card existing ? existing : new Card(photoGrid);
            if (photoGrid) {
                var item = photos.get(index);
                card.setContentDescription(item.title().isEmpty()
                        ? getString(R.string.photo, index + 1) : item.title());
                images.loadInto(item.preview(), 480, card.image);
            } else {
                var item = collections.get(index);
                String title = titleOf(item);
                String count = item.count() > 0
                        ? getResources().getQuantityString(R.plurals.photo_count, item.count(), item.count()) : "";
                card.title.setText(title);
                card.count.setText(count);
                card.count.setVisibility(count.isEmpty() ? View.GONE : View.VISIBLE);
                card.setContentDescription(count.isEmpty() ? title : title + ", " + count);
                images.loadInto(item.cover(), 480, card.image);
            }
            return card;
        }
    }

    private final class Card extends FrameLayout {
        private final ImageView image;
        private final TextView title;
        private final TextView count;
        private final boolean photoCard;

        Card(boolean photoCard) {
            super(MainActivity.this);
            this.photoCard = photoCard;
            setBackground(round(getColor(R.color.catalog_placeholder), 20));
            setClipToOutline(true);
            setForeground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff), null, round(Color.WHITE, 20)));
            image = new ImageView(MainActivity.this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(image, fill());
            if (photoCard) {
                title = null;
                count = null;
                return;
            }
            View shade = new View(MainActivity.this);
            shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00091610, 0xab091610, 0xf0091610}));
            addView(shade, new FrameLayout.LayoutParams(-1, dp(108), Gravity.BOTTOM));
            LinearLayout captions = vertical();
            captions.setPadding(dp(12), 0, dp(12), dp(13));
            title = text("", 17, WHITE, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            captions.addView(title);
            count = text("", 12, 0xffe0eadf, false);
            count.setPadding(0, dp(3), 0, 0);
            captions.addView(count);
            captions.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            addView(captions, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(
                    Math.round(width * (photoCard ? 1.73f : 1.34f)), MeasureSpec.EXACTLY));
        }
    }

    private final class Icon extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String glyph;

        Icon(String glyph, int color) {
            super(MainActivity.this);
            this.glyph = glyph;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            setFocusable(true);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            float scale = getResources().getDisplayMetrics().density;
            canvas.scale(scale, scale);
            switch (glyph) {
                case "refresh" -> {
                    canvas.drawArc(-7, -7, 7, 7, -115, 295, false, paint);
                    canvas.drawLine(6, -5, 6, -10, paint);
                    canvas.drawLine(6, -5, 1, -5, paint);
                }
                case "download" -> {
                    canvas.drawLine(0, -8, 0, 3, paint);
                    canvas.drawLine(-4, -1, 0, 3, paint);
                    canvas.drawLine(4, -1, 0, 3, paint);
                    canvas.drawLine(-7, 7, 7, 7, paint);
                }
                default -> {
                    int dir = glyph.equals("back") ? -1 : 1;
                    canvas.drawLine(-7, 0, 7, 0, paint);
                    canvas.drawLine(dir * 7, 0, dir, -6, paint);
                    canvas.drawLine(dir * 7, 0, dir, 6, paint);
                }
            }
            canvas.restore();
        }
    }
}
