package io.github.skb8.mosaic;

import android.util.LruCache;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

final class WallpaperCatalog {
    record Wallpaper(MagazineApi.Collection collection, MagazineApi.Photo photo) {}
    record Cursor(int page, int offset) {
        static final Cursor START = new Cursor(1, 0);
    }
    record Batch(List<Wallpaper> wallpapers, List<MagazineApi.Collection> collections, Cursor next) {}
    private record AlbumKey(String id, String ratio) {}

    private static final int ALBUMS_PER_BATCH = 4;
    private final MagazineApi api;
    private final ExecutorService albums = Executors.newFixedThreadPool(ALBUMS_PER_BATCH);
    private final LruCache<Integer, MagazineApi.Page> featured = new LruCache<>(12);
    private final LruCache<AlbumKey, List<MagazineApi.Photo>> photos = new LruCache<>(32);
    private final ConcurrentHashMap<AlbumKey, FutureTask<List<MagazineApi.Photo>>> pending =
            new ConcurrentHashMap<>();

    WallpaperCatalog(MagazineApi api) { this.api = api; }

    MagazineApi.Page featured(int page) throws Exception {
        var cached = featured.get(page);
        if (cached != null) return cached;
        var result = api.collections(MagazineApi.FEATURED, page);
        featured.put(page, result);
        return result;
    }

    List<MagazineApi.Photo> photos(String id, String ratio) throws Exception {
        AlbumKey key = new AlbumKey(id, ratio);
        var cached = photos.get(key);
        if (cached != null) return cached;
        var task = new FutureTask<>(() -> {
            var existing = photos.get(key);
            if (existing != null) return existing;
            var result = api.photos(id, ratio);
            if (result.isEmpty() && !"20:9".equals(ratio)) result = api.photos(id, "20:9");
            if (!result.isEmpty()) photos.put(key, result);
            return result;
        });
        var running = pending.putIfAbsent(key, task);
        if (running != null) return running.get();
        try {
            task.run();
            return task.get();
        } finally {
            pending.remove(key, task);
        }
    }

    Batch batch(Cursor cursor, String ratio) throws Exception {
        var source = featured(cursor.page());
        int limit = Math.min(cursor.offset() + ALBUMS_PER_BATCH, source.items().size());
        var collections = source.items().subList(Math.min(cursor.offset(), limit), limit);
        List<Callable<List<MagazineApi.Photo>>> requests = new ArrayList<>();
        for (var collection : collections) requests.add(() -> photos(collection.id(), ratio));

        List<List<MagazineApi.Photo>> groups = new ArrayList<>();
        int largest = 0;
        ExecutionException failure = null;
        for (var result : albums.invokeAll(requests)) {
            try {
                var group = result.get();
                groups.add(group);
                largest = Math.max(largest, group.size());
            } catch (ExecutionException error) {
                failure = error;
                groups.add(Collections.emptyList());
            }
        }
        if (largest == 0 && failure != null) throw failure;
        List<Wallpaper> mixed = new ArrayList<>();
        for (int i = 0; i < largest; i++) {
            for (int j = 0; j < groups.size(); j++) {
                if (i < groups.get(j).size()) mixed.add(new Wallpaper(collections.get(j), groups.get(j).get(i)));
            }
        }
        Cursor next = limit < source.items().size() ? new Cursor(cursor.page(), limit)
                : source.more() ? new Cursor(cursor.page() + 1, 0) : null;
        return new Batch(mixed, source.items(), next);
    }

    void clearFeatured() { featured.evictAll(); }
    void close() { albums.shutdownNow(); }
}
