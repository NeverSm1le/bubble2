package com.nkanaev.comics.managers;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.nkanaev.comics.Constants;
import com.nkanaev.comics.MainApplication;
import com.nkanaev.comics.model.Comic;
import com.nkanaev.comics.model.Storage;
import com.nkanaev.comics.parsers.Parser;
import com.nkanaev.comics.parsers.ParserFactory;
import com.nkanaev.comics.view.CoverImageView;
import com.squareup.picasso.Picasso;
import com.squareup.picasso.Request;
import com.squareup.picasso.RequestHandler;

import java.io.*;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;


public class LocalCoverHandler extends RequestHandler {

    public interface OnComicUpdatedListener {
        void onComicUpdated(int comicId, String type, int numPages);
    }

    private final static String HANDLER_URI = "localcover";
    private static final List<OnComicUpdatedListener> sListeners = new CopyOnWriteArrayList<>();
    private Context mContext;

    public LocalCoverHandler(Context context) {
        mContext = context;
    }

    public static void addComicUpdatedListener(OnComicUpdatedListener listener) {
        if (listener != null && !sListeners.contains(listener)) {
            sListeners.add(listener);
        }
    }

    public static void removeComicUpdatedListener(OnComicUpdatedListener listener) {
        sListeners.remove(listener);
    }

    private static void notifyComicUpdated(final int comicId, final String type, final int numPages) {
        if (sListeners.isEmpty())
            return;

        // Dispatch on main thread so active grid adapters can update in-memory Comic metadata without re-querying DB.
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                for (OnComicUpdatedListener listener : sListeners) {
                    listener.onComicUpdated(comicId, type, numPages);
                }
            }
        });
    }

    @Override
    public boolean canHandleRequest(Request data) {
        return data != null && data.uri != null && HANDLER_URI.equals(data.uri.getScheme());
    }

    @Override
    public Result load(Request data, int networkPolicy) throws IOException {
        Bitmap cover = getCover(data.uri, null);
        return new Result(cover, Picasso.LoadedFrom.DISK);
    }

    public static Bitmap createCover(Comic c, InputStream is) throws IOException {
        if (c == null)
            return null;

        return getCover(getComicCoverUri(c), is);
    }

    public static Bitmap getCover(Comic c) throws IOException {
        if (c == null)
            return null;

        return getCover(getComicCoverUri(c), null);
    }

    private static Bitmap getCover(Uri comicUri, InputStream coverStream) throws IOException {
        if (comicUri == null)
            throw new IOException("comicUri is null.");

        Context ctx = MainApplication.getAppContext();

        String fragment = comicUri.getFragment();
        if (fragment == null || fragment.isEmpty())
            throw new IOException("Missing comic id in uri '" + comicUri + "'.");

        final int id;
        try {
            id = Integer.parseInt(fragment);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid comic id in uri '" + comicUri + "'.", e);
        }

        // Comic may have been deleted from DB mid-scan before Picasso processes the request.
        Comic c = Storage.getStorage(ctx).getComic(id);
        if (c == null || c.getFile() == null)
            throw new IOException("Comic not found for id " + id + ".");

        File coverFile = Utils.getCoverCacheFile(c);
        if (coverFile == null)
            throw new IOException("Could not resolve cover cache file for '" + comicUri + "'.");

        // reuse saved cover cache file
        if (coverFile.isFile()) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            // Bitmap.Config.HARDWARE uses less memory
            if (Utils.isOreoOrLater())
                options.inPreferredConfig = Bitmap.Config.HARDWARE;
            Bitmap bitmap = BitmapFactory.decodeFile(coverFile.getAbsolutePath(), options);
            if (bitmap != null)
                return bitmap;
        }

        Parser parser = null;
        BufferedInputStream bis = null;
        FileOutputStream outputStream = null;
        try {
            InputStream stream;
            if (coverStream != null) {
                stream = coverStream;
            } else {
                parser = ParserFactory.create(comicUri.getPath());

                if (parser == null)
                    throw new IOException("no parser for '" + comicUri + "'.");
                int numPages = parser.numPages();
                if (numPages < 1)
                    throw new IOException("comic '" + comicUri + "' has no pages.");

                stream = parser.getPage(0);
                if (stream == null)
                    throw new IOException("empty cover stream for '" + comicUri + "'.");

                // update db entry
                String type = parser.getType();
                Storage.getStorage(ctx).updateBook(c.getId(), type, numPages);
                notifyComicUpdated(c.getId(), type, numPages);
            }

            bis = new BufferedInputStream(stream);
            byte[] data = Utils.toByteArray(bis);

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (options.outWidth <= 0 || options.outHeight <= 0)
                throw new IOException("invalid image dimensions for '" + comicUri + "'.");

            options.inSampleSize = Utils.calculateInSampleSize(options,
                    Constants.COVER_THUMBNAIL_WIDTH, Constants.COVER_THUMBNAIL_HEIGHT);
            options.inJustDecodeBounds = false;
            //options.inPreferredConfig = Bitmap.Config.RGB_565;

            Bitmap result = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (result == null)
                throw new IOException("failed to decode cover bitmap for '" + comicUri + "'.");

            // crop result to coverlike dimensions if needed
            int height = result.getHeight();
            int width = result.getWidth();
            int hLimit = (int) (width * (1 / CoverImageView.FACTOR));
            int wLimit = (int) (height * (2.5 * CoverImageView.FACTOR));
            Bitmap oldResult = result;
            if (height > width && height > hLimit && hLimit > 0) {
                result = Bitmap.createBitmap(result, 0, 0, width, hLimit);
                oldResult.recycle();
            } else if (width > height && width > wLimit && wLimit > 0 && width - wLimit - 1 >= 0) {
                result = Bitmap.createBitmap(result, width - wLimit - 1, 0, wLimit, height);
                oldResult.recycle();
            }

            // corner case, cache folder might be missing
            File folder = coverFile.getParentFile();
            if (folder != null && !folder.exists())
                folder.mkdirs();

            // cache result
            synchronized (LocalCoverHandler.class) {
                outputStream = new FileOutputStream(coverFile);
                boolean success = result.compress(Bitmap.CompressFormat.JPEG, 85, outputStream);
                if (!success)
                    coverFile.delete();
            }

            return result;
        } catch (Exception e) {
            Log.e("LocalCoverHandler.getCover", c.getFile().toString(), e);
            if (!(e instanceof IOException))
                e = new IOException(e);
            throw (IOException) e;
        } finally {
            Utils.close(parser);
            Utils.close(bis);
            Utils.close(outputStream);
        }

    }

    public static Uri getComicCoverUri(Comic comic) {
        Uri.Builder b = new Uri.Builder().scheme(HANDLER_URI);
        if (comic != null && comic.getFile() != null) {
            b.path(comic.getFile().getAbsolutePath());
            // fragment containing the db id is actually used
            b.fragment(String.valueOf(comic.getId()));
        }
        return b.build();
    }
}
