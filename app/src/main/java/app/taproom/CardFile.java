package app.taproom;

import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/** Finds out what kind of character card a file is. */
final class CardFile {
    private CardFile() { }

    static String name(Uri u) {
        try {
            Cursor c = App.context().getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c == null) return "";
            try { return c.moveToFirst() && c.getString(0) != null ? c.getString(0) : ""; } finally { c.close(); }
        } catch (RuntimeException e) { return ""; }
    }

    /** Goes by the contents first, because phones often lose or change the end of a file's name. Empty when it is no card. */
    static String format(File f, String name) throws IOException {
        byte[] b = new byte[64];
        int n;
        FileInputStream in = new FileInputStream(f);
        try { n = in.read(b); } finally { in.close(); }
        if (n < 4) return "";
        String start = new String(b, 0, n, "ISO-8859-1"), end = name.toLowerCase(Locale.ROOT).replaceAll("^.*\\.", "");
        if (start.startsWith("\u0089PNG")) return "png";
        if (start.replaceAll("^[\\u00EF\\u00BB\\u00BF\\s]+", "").startsWith("{")) return "json";
        if (end.equals("byaf") || end.equals("charx") || end.equals("yaml") || end.equals("yml")) return end;
        return start.startsWith("PK") ? "charx" : "";
    }
}
