package app.taproom;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** Reads pictures that the person chose on the phone. */
final class Photos {
    static final class Ready { byte[] bytes; String format; }

    private Photos() { }

    /** Writes an upright JPEG whose short side keeps at least this many pixels. */
    static boolean jpeg(Uri from, OutputStream to, int side) throws IOException {
        File copy = copy(from);
        try { return copy != null && jpeg(copy, to, side); } finally { if (copy != null) copy.delete(); }
    }

    /** PNG, GIF and WebP go as they are, so they keep their transparency and movement. Everything else becomes a JPEG. */
    static Ready read(Uri from) throws IOException {
        File copy = copy(from);
        if (copy == null) return null;
        try {
            byte[] b = new byte[12];
            FileInputStream in = new FileInputStream(copy);
            try { if (in.read(b) < 12) return null; } finally { in.close(); }
            String start = new String(b, "ISO-8859-1");
            Ready r = new Ready();
            r.format = start.startsWith("\u0089PNG") ? "png" : start.startsWith("GIF8") ? "gif" : start.startsWith("RIFF") && start.endsWith("WEBP") ? "webp" : "jpg";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (r.format.equals("jpg") || copy.length() > 12 << 20) {
                r.format = "jpg";
                if (!jpeg(copy, out, 1600)) return null;
            } else pour(new FileInputStream(copy), out);
            r.bytes = out.toByteArray();
            return r;
        } finally { copy.delete(); }
    }

    /** A picture for an avatar, as a file. PNG stays PNG because of its transparency. Null when it can't be read. */
    static File avatar(Uri from) throws IOException {
        File copy = copy(from), out = null;
        if (copy == null) return null;
        try {
            byte[] b = new byte[4];
            FileInputStream in = new FileInputStream(copy);
            try { if (in.read(b) < 4) return null; } finally { in.close(); }
            boolean png = b[1] == 'P' && b[2] == 'N' && b[3] == 'G' && copy.length() < 12 << 20;
            out = File.createTempFile("avatar", png ? ".png" : ".jpg", App.cache());
            if (png) { pour(new FileInputStream(copy), new FileOutputStream(out)); return out; }
            FileOutputStream to = new FileOutputStream(out);
            boolean whole;
            try { whole = jpeg(copy, to, 1024); } finally { to.close(); }
            if (whole) return out;
            out.delete();
            return null;
        } finally { copy.delete(); }
    }

    static File copy(Uri from) throws IOException {
        InputStream in = App.context().getContentResolver().openInputStream(from);
        if (in == null) return null;
        File copy = File.createTempFile("chosen", null, App.cache());
        try { pour(in, new FileOutputStream(copy)); } catch (IOException e) { copy.delete(); throw e; }
        return copy;
    }

    private static void pour(InputStream in, OutputStream out) throws IOException {
        try {
            byte[] b = new byte[65536];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        } finally { out.close(); in.close(); }
    }

    private static boolean jpeg(File copy, OutputStream to, int side) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(copy.getPath(), o);
        int sample = 1;
        while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= side) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap p = BitmapFactory.decodeFile(copy.getPath(), o);
        if (p == null) return false;
        // Cameras store a photo as the sensor saw it and only note which way was up.
        int way = 1;
        try { way = new ExifInterface(copy.getPath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1); } catch (IOException ignored) { }
        int turn = way == 6 ? 90 : way == 3 ? 180 : way == 8 ? 270 : 0;
        if (turn != 0) { Matrix m = new Matrix(); m.setRotate(turn); p = Bitmap.createBitmap(p, 0, 0, p.getWidth(), p.getHeight(), m, true); }
        return p.compress(Bitmap.CompressFormat.JPEG, 90, to);
    }
}
