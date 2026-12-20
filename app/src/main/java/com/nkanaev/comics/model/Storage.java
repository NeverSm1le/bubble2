package com.nkanaev.comics.model;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.provider.BaseColumns;
import android.util.Log;
import com.nkanaev.comics.MainApplication;
import com.nkanaev.comics.managers.IgnoreCaseComparator;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;


public class Storage {
    public static abstract class Book implements BaseColumns {
        public static final String TABLE_NAME = "book";

        public static final String COLUMN_NAME_ID = "id";
        public static final String COLUMN_NAME_FILEPATH = "path";
        public static final String COLUMN_NAME_FILENAME = "name";
        public static final String COLUMN_NAME_NUM_PAGES = "num_pages";
        public static final String COLUMN_NAME_CURRENT_PAGE = "cur_page";
        public static final String COLUMN_NAME_TYPE = "type";
        public static final String COLUMN_NAME_UPDATED_AT = "updated_at";

        public static final String[] columns = {
                Book.COLUMN_NAME_ID,
                Book.COLUMN_NAME_FILEPATH,
                Book.COLUMN_NAME_FILENAME,
                Book.COLUMN_NAME_NUM_PAGES,
                Book.COLUMN_NAME_CURRENT_PAGE,
                Book.COLUMN_NAME_TYPE,
                Book.COLUMN_NAME_UPDATED_AT
        };
    }

    public class ComicDbHelper extends SQLiteOpenHelper {
        public static final int DATABASE_VERSION = 2;
        public static final String DATABASE_NAME = "comics.db";

        public ComicDbHelper(Context context) {
            super(context, DATABASE_NAME, null, DATABASE_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            final String sql = "CREATE TABLE " + Book.TABLE_NAME + " ("
                    + Book.COLUMN_NAME_ID + " INTEGER PRIMARY KEY,"
                    + Book.COLUMN_NAME_FILEPATH + " TEXT,"
                    + Book.COLUMN_NAME_FILENAME + " TEXT,"
                    + Book.COLUMN_NAME_NUM_PAGES + " INTEGER,"
                    + Book.COLUMN_NAME_CURRENT_PAGE + " INTEGER DEFAULT 0,"
                    + Book.COLUMN_NAME_TYPE + " TEXT,"
                    + Book.COLUMN_NAME_UPDATED_AT + " INTEGER"
                    + ")";
            db.execSQL(sql);
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            if (oldVersion < 2) {
                db.execSQL("ALTER TABLE " + Book.TABLE_NAME + " ADD COLUMN " + Book.COLUMN_NAME_UPDATED_AT + " INTEGER");
            }
        }
    }

    private ComicDbHelper mDbHelper;
    private static Storage mSharedInstance;

    private static final String SORT_ORDER = "lower(" + Book.COLUMN_NAME_FILEPATH + "|| '/' || " + Book.COLUMN_NAME_FILENAME + ") ASC";

    private Storage(Context context) {
        // Hold only application context so singleton Storage never leaks an Activity.
        Context appContext = context != null ? context.getApplicationContext() : null;
        if (appContext == null) {
            appContext = MainApplication.getAppContext();
        }
        mDbHelper = new ComicDbHelper(appContext);
    }

    public static Storage getStorage(Context context) {
        if (mSharedInstance == null) {
            synchronized (Storage.class) {
                if (mSharedInstance == null) {
                    mSharedInstance = new Storage(context);
                }
            }
        }
        return mSharedInstance;
    }

    public void clearStorage() {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        db.delete(Book.TABLE_NAME, null, null);
    }

    private ContentValues buildContentValues(File filepath, String type, Integer numPages) {
        ContentValues cv = new ContentValues();
        if (filepath != null) {
            File parent = filepath.getParentFile();
            cv.put(Book.COLUMN_NAME_FILEPATH, parent != null ? parent.getAbsolutePath() : "");
            cv.put(Book.COLUMN_NAME_FILENAME, filepath.getName());
        }

        if (type != null)
            cv.put(Book.COLUMN_NAME_TYPE, type);

        if (numPages != null)
            cv.put(Book.COLUMN_NAME_NUM_PAGES, numPages);

        return cv;
    }

    public void addBook(File filepath, String type, int numPages) {
        ContentValues cv = buildContentValues(filepath, type, numPages);
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        db.insert(Book.TABLE_NAME, "null", cv);
    }

    public void updateBook(int comicId, String type, int numPages) {
        ContentValues cv = buildContentValues(null, type, numPages);
        // protect from empty changesets, db.update() would throw exception
        if (cv == null || cv.size() < 1)
            return;
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        String whereClause = Book.COLUMN_NAME_ID + " = ?";
        String[] whereArgs = new String[]{Integer.toString(comicId)};
        db.update(Book.TABLE_NAME, cv, whereClause, whereArgs);
    }

    public void resetBook(int comicId) {
        Comic c = getComic(comicId);
        // prevent NPE if id does not exist
        if (c == null)
            return;

        removeComic(comicId);
        addBook(c.getFile(), c.getType(), c.getTotalPages());
    }

    public void removeComic(int comicId) {
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        String whereClause = Book.COLUMN_NAME_ID + " = ?";
        String[] whereArgs = new String[]{Integer.toString(comicId)};
        db.delete(Book.TABLE_NAME, whereClause, whereArgs);
    }

    public ArrayList<Comic> listDirectoryComics() {
        SQLiteDatabase db = mDbHelper.getReadableDatabase();

        Cursor c = db.query(
                Book.TABLE_NAME, Book.columns, null, null,
                null, null,
                SORT_ORDER);

        try {
            if (c.getCount() == 0)
                return new ArrayList<>();

            HashMap<String, Comic> dirComics = new HashMap<>();
            Comparator comparator = new IgnoreCaseComparator() {
                @Override
                public String stringValue(Object o) {
                    return o.toString();
                }
            };
            c.moveToFirst();
            do {
                String filepath = c.getString(c.getColumnIndex(Book.COLUMN_NAME_FILEPATH));
                // initial entry
                if (!dirComics.containsKey(filepath)) {
                    dirComics.put(filepath, comicFromCursor(c));
                    continue;
                }
                // find first with more accurate natural sort comparator
                String fileNameOld = dirComics.get(filepath).getFile().getName();
                String fileNameNew = c.getString(c.getColumnIndex(Book.COLUMN_NAME_FILENAME));
                if (comparator.compare(fileNameOld, fileNameNew) > 0)
                    dirComics.put(filepath, comicFromCursor(c));
            } while (c.moveToNext());

            return new ArrayList<>(dirComics.values());
        } finally {
            c.close();
        }
    }

    public ArrayList<Comic> listComics() {
        return listComics(null, null);
    }

    public ArrayList<Comic> listComics(String path) {
        return listComics(path, null);
    }

    public ArrayList<Comic> listComics(String path, String fileName) {
        SQLiteDatabase db = mDbHelper.getReadableDatabase();

        // Use parameterized selectionArgs so paths/filenames containing quotes never break SQL.
        StringBuilder selection = new StringBuilder();
        ArrayList<String> args = new ArrayList<>();
        if (path != null) {
            selection.append(Book.COLUMN_NAME_FILEPATH).append(" = ?");
            args.add(path);
        }
        if (fileName != null) {
            if (selection.length() > 0)
                selection.append(" AND ");
            selection.append(Book.COLUMN_NAME_FILENAME).append(" = ?");
            args.add(fileName);
        }
        String selectionStr = selection.length() > 0 ? selection.toString() : null;
        String[] selectionArgs = args.isEmpty() ? null : args.toArray(new String[0]);

        Cursor c = db.query(Book.TABLE_NAME, Book.columns, selectionStr, selectionArgs, null, null, SORT_ORDER);
        ArrayList<Comic> comics = new ArrayList<>();
        try {
            if (c.moveToFirst()) {
                do {
                    comics.add(comicFromCursor(c));
                } while (c.moveToNext());
            }
        } finally {
            c.close();
        }

        return comics;
    }

    public long getPathLatestUpdatedAt(String path) {
        if (path == null)
            return 0;

        SQLiteDatabase db = mDbHelper.getReadableDatabase();
        String selection = Book.COLUMN_NAME_FILEPATH + " = ?";
        String[] selectionArgs = new String[]{path};
        Cursor c = db.query(Book.TABLE_NAME, Book.columns, selection, selectionArgs,
                null, null, Book.COLUMN_NAME_UPDATED_AT + " DESC", "0,1");

        long time = 0;
        try {
            if (c.moveToFirst()) {
                time = c.getLong(c.getColumnIndex(Book.COLUMN_NAME_UPDATED_AT));
                Log.d("", "" + time);
            }
        } finally {
            c.close();
        }

        return time;
    }

    public Comic getComic(int comicId) {
        SQLiteDatabase db = mDbHelper.getReadableDatabase();
        String order = Book.COLUMN_NAME_FILEPATH + " DESC";
        String selection = Book.COLUMN_NAME_ID + " = ?";
        String[] selectionArgs = new String[]{Integer.toString(comicId)};
        Cursor c = db.query(Book.TABLE_NAME, Book.columns, selection, selectionArgs, null, null, order);

        try {
            if (c.getCount() != 1) {
                return null;
            }

            c.moveToFirst();
            return comicFromCursor(c);
        } finally {
            c.close();
        }
    }

    private Comic comicFromCursor(Cursor c) {
        int id = c.getInt(c.getColumnIndex(Book.COLUMN_NAME_ID));
        String path = c.getString(c.getColumnIndex(Book.COLUMN_NAME_FILEPATH));
        String name = c.getString(c.getColumnIndex(Book.COLUMN_NAME_FILENAME));
        int numPages = c.getInt(c.getColumnIndex(Book.COLUMN_NAME_NUM_PAGES));
        int currentPage = c.getInt(c.getColumnIndex(Book.COLUMN_NAME_CURRENT_PAGE));
        String type = c.getString(c.getColumnIndex(Book.COLUMN_NAME_TYPE));
        long updatedAt = c.getLong(c.getColumnIndex(Book.COLUMN_NAME_UPDATED_AT));

        return new Comic(this, id, path, name, type, numPages, currentPage, updatedAt);
    }

    public void bookmarkPage(int comicId, int page) {
        ContentValues values = new ContentValues();
        values.put(Book.COLUMN_NAME_CURRENT_PAGE, page);
        values.put(Book.COLUMN_NAME_UPDATED_AT, System.currentTimeMillis() / 1000);
        String filter = Book.COLUMN_NAME_ID + " = ?";
        String[] whereArgs = new String[]{Integer.toString(comicId)};
        SQLiteDatabase db = mDbHelper.getWritableDatabase();
        db.update(Book.TABLE_NAME, values, filter, whereArgs);
    }

    public Comic getPrevComic(Comic comic) {
        return getNextComic(comic, new IgnoreCaseComparator.Reverse() {
            @Override
            public String stringValue(Object o) {
                return ((Comic) o).getFile().getName();
            }
        });
    }

    public Comic getNextComic(Comic comic) {
        return getNextComic(comic, new IgnoreCaseComparator() {
            @Override
            public String stringValue(Object o) {
                return ((Comic) o).getFile().getName();
            }
        });
    }

    // return next Comic or null, if comic was last
    // according to Comparator order
    private Comic getNextComic(Comic comic, Comparator comparator) {
        Comic next = null;
        ArrayList<Comic> comics = listComics(comic.getFile().getParent());
        for (Comic candidate : comics) {
            if (comparator.compare(candidate, comic) > 0 &&
                    (next == null || comparator.compare(candidate, next) < 0))
                next = candidate;
        }
        return next;
    }
}
