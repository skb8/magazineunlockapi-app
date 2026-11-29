package io.github.skb8.mosaic;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class ImageLoader {
    interface Callback { void loaded(Bitmap bitmap); }

    private final ImageStore store;
    private final ExecutorService fullImages = Executors.newFixedThreadPool(2);
    private final ExecutorService prefetch = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12));
    private final Set<String> queued = ConcurrentHashMap.newKeySet();
    private final ExecutorService workers = Executors.newFixedThreadPool(4);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<Key, Bitmap> cache = new LruCache<>(24 * 1024 * 1024) {
        @Override protected int sizeOf(Key key, Bitmap bitmap) {
            return bitmap.getAllocationByteCount();
        }
    };
    private final Map<Key, List<Callback>> pending = new HashMap<>();
    private boolean closed;

    private record Key(String url, int limit) {}

    ImageLoader(ImageStore store) { this.store = store; }

    void loadInto(String url, int limit, ImageView view) {
        Object token = new Object();
        view.setTag(token);
        view.setImageDrawable(null);
        load(url, limit, result -> {
            if (view.getTag() == token && result != null) view.setImageBitmap(result);
        });
    }

    void load(String url, int limit, Callback callback) {
        if (closed) return;
        if (url == null || url.isEmpty()) {
            callback.loaded(null);
            return;
        }
        Key key = new Key(url, limit);
        Bitmap hit = cache.get(key);
        if (hit != null) {
            callback.loaded(hit);
            return;
        }
        List<Callback> requests = pending.get(key);
        if (requests != null) {
            requests.add(callback);
            return;
        }
        requests = new ArrayList<>();
        requests.add(callback);
        pending.put(key, requests);
        (limit >= 1000 ? fullImages : workers).execute(() -> {
            Bitmap bitmap = decode(key);
            main.post(() -> {
                List<Callback> waiting = pending.remove(key);
                if (waiting == null) return;
                if (bitmap != null) cache.put(key, bitmap);
                for (Callback request : waiting) request.loaded(bitmap);
            });
        });
    }

    void prefetch(String url) {
        if (closed || url.isEmpty() || !queued.add(url)) return;
        try {
            prefetch.execute(() -> {
                try {
                    if (!store.contains(url)) store.bytes(url);
                } catch (IOException ignored) {
                    // Opening the photo gives the request another chance.
                } finally {
                    queued.remove(url);
                }
            });
        } catch (RejectedExecutionException ignored) {
            queued.remove(url);
        }
    }

    void close() {
        closed = true;
        pending.clear();
        cache.evictAll();
        workers.shutdownNow();
        fullImages.shutdownNow();
        prefetch.shutdownNow();
        queued.clear();
    }

    private Bitmap decode(Key key) {
        try {
            byte[] data = store.bytes(key.url());
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            int side = Math.max(options.outWidth, options.outHeight);
            if (side <= 0) return null;
            int sample = 1;
            while (side / sample > key.limit() * 2) sample *= 2;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, options);
        } catch (IOException ignored) {
            return null;
        }
    }
}
