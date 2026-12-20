package com.nkanaev.comics.managers;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;
import com.nkanaev.comics.parsers.*;
import com.squareup.picasso.Picasso;
import com.squareup.picasso.Request;
import com.squareup.picasso.RequestHandler;

import java.io.IOException;
import java.io.InputStream;


public class LocalComicHandler extends RequestHandler {
    private final static String HANDLER_URI = "localcomic";
    private final Parser mParser;

    public LocalComicHandler(Parser parser) {
        mParser = parser;
    }

    @Override
    public boolean canHandleRequest(Request request) {
        return request != null && request.uri != null && HANDLER_URI.equals(request.uri.getScheme());
    }

    @Override
    public Result load(Request request, int networkPolicy) throws IOException {
        String fragment = request.uri.getFragment();
        if (fragment == null || fragment.isEmpty())
            throw new IOException("Missing page number in uri: " + request.uri);

        final int pageNum;
        try {
            pageNum = Integer.parseInt(fragment);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid page number in uri: " + request.uri, e);
        }

        InputStream stream = mParser.getPage(pageNum);
        if (stream == null)
            throw new IOException("Null stream for page " + pageNum);

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try {
            BitmapFactory.decodeStream(stream, null, options);
        } finally {
            Utils.close(stream);
        }
        int w = options.outWidth;
        int h = options.outHeight;
        String id = w + "x" + h;
        int maxMemorySize = Utils.bitmapMaxMemorySize();

        options = new BitmapFactory.Options();
        // dying on mangastrips with GL error, max texture size?
        if (false && Utils.isOreoOrLater() && Math.max(w, h) <= Utils.glMaxTextureSize())
            options.inPreferredConfig = Bitmap.Config.HARDWARE;
        // assuming default 4byte Bitmap.Config.ARGB_8888
        if (maxMemorySize > 0 && (long) w * h * 4 > maxMemorySize) {
            // check if resample is needed assuming 4byte Bitmap.Config.ARGB_4444
            int inSampleSize = 1;
            while ((long) w * h * 4 > maxMemorySize) {
                inSampleSize *= 2;
                h /= 2;
                w /= 2;
            }
            options.inSampleSize = inSampleSize;
            Log.d("inSampleSize " + id, String.valueOf(inSampleSize));
        }

        stream = mParser.getPage(pageNum);
        if (stream == null)
            throw new IOException("Null stream for page " + pageNum);

        Bitmap result;
        try {
            result = BitmapFactory.decodeStream(stream, null, options);
        } finally {
            Utils.close(stream);
        }

        // Throw IOException on corrupt/unreadable page so Picasso triggers onBitmapFailed cleanly.
        if (result == null) {
            throw new IOException("Failed to decode bitmap for page " + pageNum);
        }
        if (Utils.isKitKatOrLater()) {
            int m = result.getAllocationByteCount();
            Log.d("alloc " + id, String.valueOf(m));
        }
        // Bitmap.getConfig() can return null (e.g. HARDWARE or unusual formats).
        Bitmap.Config config = result.getConfig();
        Log.d("config " + id, config != null ? config.toString() : "null");
/*
        Bitmap oldResult = result;
        // make extra sure result ist 565
        if (false && result != null) {
            result = result.copy(Bitmap.Config.RGB_565, false);
            Utils.close(oldResult);
        }
*/
        return new Result(result, Picasso.LoadedFrom.DISK);
        //return new Result(Okio.source(stream), Picasso.LoadedFrom.DISK);
    }

/*  // trial to adapt to picasso 3.0.0-alpha
    // keeping this for reference.
    @Override
    public void load(@NotNull Picasso picasso, @NotNull Request request, @NotNull Callback callback) throws IOException {
        InputStream stream = null;
        Bitmap bitmap = null;
        try {
            int pageNum = Integer.parseInt(request.uri.getFragment());
            stream = mParser.getPage(pageNum);
            //return new Result(stream, Picasso.LoadedFrom.DISK);
            bitmap = BitmapFactory.decodeStream(stream);
            Result result = new Result.Bitmap(bitmap, Picasso.LoadedFrom.DISK, 0);
            callback.onSuccess(result);
        } catch (Throwable e) {
            callback.onError(e);
        }
        finally {
            Utils.close(stream);
        }
    }
*/

    public Uri getPageUri(int pageNum) {
        return new Uri.Builder()
                .scheme(HANDLER_URI)
                .authority("")
                .fragment(Integer.toString(pageNum))
                .build();
    }
}
