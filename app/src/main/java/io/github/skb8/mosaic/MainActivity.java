package io.github.skb8.mosaic;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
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
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int BG = 0xfff7f6f0;
    private static final int TEXT = 0xff1b2620;
    private static final int SECONDARY = 0xff4c6054;
    private static final int GREEN = 0xff255645;
    private static final int CHIP = 0xffe9eee4;
    private static final int DARK = 0xff101411;
    private static final int DARK_BUTTON = 0xff2a322c;
    private static final int WHITE = 0xfff8f9f4;

    private final MagazineApi api = new MagazineApi();
    private final ExecutorService network = Executors.newFixedThreadPool(3);
    private final ImageLoader images = new ImageLoader();
    private final List<MagazineApi.Category> categories = new ArrayList<>();
    private final List<MagazineApi.Collection> collections = new ArrayList<>();
    private final List<MagazineApi.Photo> photos = new ArrayList<>();
    private final Set<String> shownCollections = new HashSet<>();

    private FrameLayout root;
    private LinearLayout home;
    private LinearLayout detail;
    private LinearLayout viewer;
    private LinearLayout chipRow;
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
    private Icon zoom;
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
        if (state != null) activeCategory = state.getInt("category", MagazineApi.FEATURED);
        buildHome();
        show(home);
        loadCategories();
        reloadCatalog();
        if (state != null && state.getString("collectionId") != null) {
            openCollection(new MagazineApi.Collection(state.getString("collectionId"),
                    state.getString("collectionTitle", ""), state.getString("collectionText", ""),
                    "", state.getInt("collectionCount")), state.getInt("photo", -1));
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("category", activeCategory);
        if (current != null) {
            state.putString("collectionId", current.id());
            state.putString("collectionTitle", current.title());
            state.putString("collectionText", current.description());
            state.putInt("collectionCount", current.count());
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
        super.onDestroy();
    }

    private void buildHome() {
        home = vertical();
        LinearLayout top = row();
        top.setPadding(dp(20), dp(14), dp(16), dp(9));
        LinearLayout name = vertical();
        name.addView(text(getString(R.string.app_name), 38, TEXT, true));
        name.addView(text(getString(R.string.catalog), 15, SECONDARY, false));
        top.addView(name, weighted());
        top.addView(icon("refresh", R.string.refresh, false, () -> {
            loadCategories();
            reloadCatalog();
        }), size(48, 48));
        home.addView(top, new LinearLayout.LayoutParams(-1, -2));

        HorizontalScrollView slider = new HorizontalScrollView(this);
        slider.setHorizontalScrollBarEnabled(false);
        slider.setFillViewport(false);
        chipRow = row();
        chipRow.setPadding(dp(18), dp(4), dp(18), dp(12));
        slider.addView(chipRow);
        home.addView(slider, new LinearLayout.LayoutParams(-1, -2));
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
        addChip(MagazineApi.FEATURED, getString(R.string.featured));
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
        int requestedCategory = activeCategory;
        int page = nextPage;
        int version = catalogVersion;
        setHomeNotice(collections.isEmpty()
                ? notice(homeContent, R.string.loading, true, null, false, false) : null);
        fetch(() -> api.collections(requestedCategory, page), result -> {
            if (version != catalogVersion) return;
            pageInFlight = false;
            if (result == null) {
                pageError = true;
                boolean bottom = !collections.isEmpty();
                setHomeNotice(notice(homeContent, bottom ? R.string.next_page_error : R.string.load_error,
                        false, this::loadPage, false, bottom));
                return;
            }
            int before = collections.size();
            for (var collection : result.items()) {
                if (shownCollections.add(collection.id())) collections.add(collection);
            }
            more = result.more() && collections.size() != before;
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
        fetch(() -> {
            List<MagazineApi.Photo> result = api.photos(collectionId, ratio);
            return result.isEmpty() && !"20:9".equals(ratio) ? api.photos(collectionId, "20:9") : result;
        }, result -> {
            if (version != detailVersion) return;
            detailContent.removeView(detailNotice);
            if (result == null) {
                detailNotice = notice(detailContent, R.string.photos_error, false,
                        () -> loadPhotos(restoredIndex), false, false);
                return;
            }
            photos.clear();
            photos.addAll(result);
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
        viewer = vertical();
        LinearLayout toolbar = row();
        toolbar.setPadding(dp(12), dp(6), dp(12), dp(4));
        toolbar.addView(icon("back", R.string.back, true, this::goBack), size(48, 48));
        photoIndexLabel = text("", 15, WHITE, true);
        photoIndexLabel.setGravity(Gravity.CENTER);
        toolbar.addView(photoIndexLabel, weighted());
        zoom = icon("zoom", R.string.zoom, true, () -> photoView.toggleZoom());
        toolbar.addView(zoom, size(48, 48));
        viewer.addView(toolbar, new LinearLayout.LayoutParams(-1, -2));

        photoContent = new FrameLayout(this);
        photoView = new PhotoView(this, this::browse);
        photoContent.addView(photoView, fill());
        viewer.addView(photoContent, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bottom = row();
        bottom.setPadding(dp(12), dp(8), dp(12), dp(8));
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
        root.addView(viewer, fill());
        show(viewer);
        renderPhoto(index);
    }

    private void browse(int direction) {
        int target = photoIndex + direction;
        if (target >= 0 && target < photos.size()) renderPhoto(target);
    }

    private void renderPhoto(int index) {
        photoIndex = index;
        int version = ++photoVersion;
        var photo = photos.get(index);
        String title = photo.title().isEmpty() ? getString(R.string.photo, index + 1) : photo.title();
        photoIndexLabel.setText(getString(R.string.photo_position, index + 1, photos.size()));
        photoTitle.setText(title);
        photoView.setContentDescription(title);
        setIconEnabled(previous, index > 0);
        setIconEnabled(next, index + 1 < photos.size());
        setIconEnabled(zoom, false);
        photoView.show(null);
        if (photoNotice != null) photoContent.removeView(photoNotice);
        photoNotice = notice(photoContent, R.string.loading, true, null, true, false);
        images.load(photo.full(), 1280, bitmap -> {
            if (version != photoVersion) return;
            if (bitmap == null && !photo.preview().equals(photo.full())) {
                images.load(photo.preview(), 1280, preview -> showPhoto(version, index, preview));
            } else {
                showPhoto(version, index, bitmap);
            }
        });
    }

    private void showPhoto(int version, int index, android.graphics.Bitmap bitmap) {
        if (version != photoVersion) return;
        photoContent.removeView(photoNotice);
        photoNotice = null;
        if (bitmap == null) {
            photoNotice = notice(photoContent, R.string.photo_error, false,
                    () -> renderPhoto(index), true, false);
        } else {
            photoView.show(bitmap);
            setIconEnabled(zoom, true);
        }
    }

    private void setIconEnabled(Icon icon, boolean enabled) {
        icon.setEnabled(enabled);
        icon.setAlpha(enabled ? 1f : 0.35f);
    }

    private void goBack() {
        if (viewer != null) {
            photoVersion++;
            root.removeView(viewer);
            viewer = null;
            photoNotice = null;
            show(detail);
        } else if (detail != null) {
            detailVersion++;
            root.removeView(detail);
            detail = null;
            detailNotice = null;
            current = null;
            show(home);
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
        if (!dark) {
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
        TextView button = text(label, 14, selected ? WHITE : GREEN, true);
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
            setBackground(round(0xffbdcec0, 20));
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
                case "zoom" -> {
                    canvas.drawCircle(-2, -2, 5.5f, paint);
                    canvas.drawLine(2, 2, 8, 8, paint);
                    canvas.drawLine(-5, -2, 1, -2, paint);
                    canvas.drawLine(-2, -5, -2, 1, paint);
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
