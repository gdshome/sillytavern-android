package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import app.taproom.core.Chat;
import app.taproom.core.Gallery;
import app.taproom.core.J;
import app.taproom.core.Setup;
import app.taproom.core.StClient;
import app.taproom.core.StException;

/** A character's page: who they are, their pictures, and the way into the chat. */
public class CharacterActivity extends Activity {
    private static final int ADD = 8, LINES = 8;
    private String avatar, name;
    private final Tiles adapter = new Tiles();
    private List<String> story = new ArrayList<String>(), pictures = new ArrayList<String>();
    private Gallery gallery;
    private boolean loading, again, adding, whole;
    private FrameLayout hero;
    private LinearLayout about;
    private TextView heading, note, add, retry;
    private Viewer viewer;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        avatar = getIntent().getStringExtra("avatar");
        name = getIntent().getStringExtra("name");
        whole = state != null && state.getBoolean("whole");
        int side = Ui.dp(this, 20);

        LinearLayout head = Ui.column(this);
        hero = new FrameLayout(this);
        hero.setBackground(new Cover(null));
        TextView title = Ui.title(this, name, 28);
        title.setPadding(side, 0, side, Ui.dp(this, 16));
        hero.addView(title, new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP, Gravity.BOTTOM));
        head.addView(hero, Ui.size(Ui.FILL, heroHeight()));
        about = Ui.column(this);
        about.setPadding(side, Ui.dp(this, 4), side, 0);
        head.addView(about);
        LinearLayout bar = Ui.row(this);
        bar.setPadding(side, Ui.dp(this, 20), side, Ui.dp(this, 8));
        heading = Ui.title(this, "Gallery", 18);
        bar.addView(heading, Ui.grow(Ui.WRAP));
        add = Ui.button(this, "Add pictures", false);
        add.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { choose(); } });
        add.setVisibility(View.GONE);
        bar.addView(add);
        head.addView(bar);
        note = Ui.text(this, "Loading…", 15, Ui.MUTED);
        note.setPadding(side, 0, side, Ui.dp(this, 12));
        note.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        head.addView(note);
        retry = Ui.button(this, "Try again", false);
        retry.setVisibility(View.GONE);
        LinearLayout.LayoutParams rp = Ui.size(Ui.WRAP, Ui.WRAP);
        rp.leftMargin = side;
        head.addView(retry, rp);
        retry.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(); } });

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, Ui.dp(this, 12));
        list.addHeaderView(head, null, false);
        list.setAdapter(adapter);
        FrameLayout body = new FrameLayout(this);
        body.addView(list, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        ImageButton back = Ui.icon(this, R.drawable.ic_back, "Back", Ui.TEXT);
        back.setBackground(Ui.press(this, Ui.round(this, 0xB3121016, 24), 24));
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        bp.setMargins(Ui.dp(this, 8), Ui.dp(this, 8), 0, 0);
        body.addView(back, bp);

        LinearLayout page = Ui.column(this);
        page.addView(body, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        TextView chat = Ui.button(this, "Chat", true);
        chat.setContentDescription("Chat with " + name);
        chat.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(CharacterActivity.this, ChatActivity.class).putExtra("avatar", avatar).putExtra("name", name).putExtra("file", "")); }
        });
        LinearLayout.LayoutParams cp = Ui.size(Ui.FILL, Ui.WRAP);
        cp.setMargins(side, Ui.dp(this, 10), side, Ui.dp(this, 12));
        page.addView(chat, cp);
        setContentView(page);

        face();
        load();
    }

    private String shown = "";

    /** Shows the character's picture, again when it was changed on the server. */
    private void face() {
        final String version = Images.version(avatar);
        if (version.equals(shown)) return;
        shown = version;
        Images.load(Images.FULL, avatar, new Images.Done() { @Override public void got(Bitmap b) { if (!isDestroyed() && version.equals(shown)) hero.setBackground(new Cover(b)); } });
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putBoolean("whole", whole); }

    /** A chat may have added pictures in the meantime. */
    @Override protected void onRestart() { super.onRestart(); load(); }

    @Override protected void onStop() { super.onStop(); if (viewer != null) viewer.left(this); }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        hero.getLayoutParams().height = heroHeight();
        hero.requestLayout();
        adapter.notifyDataSetChanged();
    }

    private int heroHeight() {
        Configuration c = getResources().getConfiguration();
        return Ui.dp(this, Math.min(c.screenWidthDp * 1.1f, c.screenHeightDp * 0.55f));
    }

    private void load() {
        // Something changed while an older answer was on its way, so ask once more afterwards.
        if (loading) { again = true; return; }
        loading = true;
        retry.setVisibility(View.GONE);
        if (gallery == null) say("Loading…");
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                Gallery g = null;
                List<String> words = null;
                String failed = null;
                try {
                    Setup s = Setup.load(client, Switcher.choices());
                    JSONObject c = Chat.character(client, avatar);
                    if (J.str(c, "name").isEmpty()) throw new StException("This character isn't on the server any more.");
                    Images.note(java.util.Collections.singletonList(c));
                    words = Gallery.story(s, c);
                    g = Gallery.open(client, s, c);
                } catch (IOException e) { failed = Ui.message(e); } catch (RuntimeException e) { failed = "This character couldn't be read (" + e + ")."; }
                final Gallery got = g;
                final List<String> told = words;
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        if (isDestroyed()) return;
                        face();
                        if (told != null && (story.isEmpty() || !told.equals(story))) { story = told; tell(); }
                        if (got != null) {
                            gallery = got;
                            pictures = got.pictures;
                            add.setVisibility(View.VISIBLE);
                            heading.setText(pictures.isEmpty() ? "Gallery" : "Gallery · " + pictures.size());
                            say(pictures.isEmpty() ? "No pictures yet. Add some, or use “Make a picture” in a chat." : "");
                            adapter.notifyDataSetChanged();
                        } else {
                            say(problem);
                            retry.setVisibility(View.VISIBLE);
                        }
                        if (again) { again = false; load(); }
                    }
                });
            }
        });
    }

    private void say(String text) { note.setText(text); note.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE); }

    /** Shows the start of the backstory. The rest of the card opens with it. */
    private void tell() {
        about.removeAllViews();
        if (story.isEmpty()) { about.addView(Ui.text(this, "This card has no backstory.", 15, Ui.MUTED)); return; }
        for (int i = 0; i < (whole ? story.size() : 2); i += 2) {
            TextView t = Ui.title(this, story.get(i), 18);
            t.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
            about.addView(t);
            TextView text = Ui.text(this, "", Appearance.textSize(), 0xFFE6E2F0);
            text.setLineSpacing(0, 1.15f);
            text.setText(Rich.format(story.get(i + 1)));
            if (whole) text.setTextIsSelectable(true); else { text.setMaxLines(LINES); text.setEllipsize(TextUtils.TruncateAt.END); }
            about.addView(text);
        }
        final TextView more = Ui.text(this, whole ? "Show less" : "Read more", 15, Ui.ACCENT);
        more.setGravity(Gravity.CENTER_VERTICAL);
        more.setMinHeight(Ui.dp(this, 48));
        more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { whole = !whole; tell(); } });
        about.addView(more);
        if (whole || story.size() > 2) return;
        // A short text needs no button. How many lines it takes is only known once it is on the screen.
        final TextView text = (TextView) about.getChildAt(1);
        text.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (text.getLayout() == null) return;
                int last = text.getLineCount() - 1;
                final boolean cut = text.getLineCount() > LINES || last >= 0 && text.getLayout().getEllipsisCount(last) > 0;
                more.post(new Runnable() { @Override public void run() { more.setVisibility(cut ? View.VISIBLE : View.GONE); } });
            }
        });
    }

    // ---- Adding and deleting ----

    private void choose() {
        if (adding || gallery == null) return;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, ADD); } catch (ActivityNotFoundException e) { Toast.makeText(this, "This phone has no app for choosing pictures.", Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code != ADD || result != RESULT_OK || data == null) { super.onActivityResult(code, result, data); return; }
        final List<Uri> all = new ArrayList<Uri>();
        ClipData many = data.getClipData();
        if (many != null) for (int i = 0; i < many.getItemCount(); i++) { if (many.getItemAt(i).getUri() != null) all.add(many.getItemAt(i).getUri()); }
        else if (data.getData() != null) all.add(data.getData());
        if (all.isEmpty()) return;
        adding = true;
        add.setText("Adding…");
        final Gallery known = gallery;
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                int saved = 0;
                String failed = "";
                try {
                    Gallery to = known;
                    // Android may have closed this screen while the pictures were being chosen.
                    if (to == null) to = Gallery.open(client, Setup.load(client, Switcher.choices()), Chat.character(client, avatar));
                    for (Uri u : all) {
                        Photos.Ready p = Photos.read(u);
                        if (p == null) { failed = "A picture couldn't be opened."; continue; }
                        to.add(p.bytes, p.format);
                        saved++;
                    }
                } catch (IOException e) { failed = Ui.message(e); } catch (RuntimeException e) { failed = "A picture couldn't be opened."; } catch (OutOfMemoryError e) { failed = "A picture is too large for this phone's memory."; }
                final String problem = failed.isEmpty() || all.size() == 1 ? failed : saved + " of " + all.size() + " pictures were added. " + failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        adding = false;
                        if (!problem.isEmpty()) Toast.makeText(App.context(), problem, Toast.LENGTH_LONG).show();
                        if (isDestroyed()) return;
                        add.setText("Add pictures");
                        load();
                    }
                });
            }
        });
    }

    private void show(int index) {
        final Gallery from = gallery;
        viewer = new Viewer(this, new ArrayList<String>(pictures), index, "", new Viewer.Delete() {
            @Override public void on(final String path) {
                new AlertDialog.Builder(CharacterActivity.this).setMessage("Delete this picture? It is removed from the server too, and chats that show it lose it. This can't be undone.")
                        .setPositiveButton("Delete", new DialogInterface.OnClickListener() { @Override public void onClick(DialogInterface d, int w) { viewer.close(); delete(from, path); } })
                        .setNegativeButton("Cancel", null).show();
            }
        });
    }

    private void delete(final Gallery from, final String path) {
        App.IO.execute(new Runnable() {
            @Override public void run() {
                String failed = null;
                try { from.delete(path); } catch (IOException e) { failed = Ui.message(e); }
                final String problem = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        if (problem != null) Toast.makeText(App.context(), problem, Toast.LENGTH_LONG).show();
                        if (!isDestroyed()) load();
                    }
                });
            }
        });
    }

    // ---- The grid ----

    private static final class Tile extends ImageView {
        Tile(Context c) { super(c); }

        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, w); }
    }

    /** Rows of square pictures. A grid view can't have the character above it. */
    private final class Tiles extends BaseAdapter {
        private int across() { return Math.max(3, getResources().getConfiguration().screenWidthDp / 130); }

        @Override public int getCount() { return (pictures.size() + across() - 1) / across(); }

        @Override public Object getItem(int i) { return i; }

        @Override public long getItemId(int i) { return i; }

        @Override public boolean areAllItemsEnabled() { return false; }

        @Override public boolean isEnabled(int i) { return false; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            CharacterActivity c = CharacterActivity.this;
            int n = across(), gap = Ui.dp(c, 3);
            LinearLayout row = (LinearLayout) old;
            if (row == null || row.getChildCount() != n) {
                row = Ui.row(c);
                row.setPadding(Ui.dp(c, 17), 0, Ui.dp(c, 17), 0);
                for (int k = 0; k < n; k++) {
                    Tile t = new Tile(c);
                    t.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    t.setBackground(Ui.round(c, Ui.RAISED, 8));
                    t.setClipToOutline(true);
                    LinearLayout.LayoutParams p = Ui.grow(Ui.WRAP);
                    p.setMargins(gap, gap, gap, gap);
                    row.addView(t, p);
                }
            }
            for (int k = 0; k < n; k++) {
                final int at = i * n + k;
                ImageView t = (ImageView) row.getChildAt(k);
                boolean used = at < pictures.size();
                t.setVisibility(used ? View.VISIBLE : View.INVISIBLE);
                if (!used) continue;
                t.setContentDescription("Picture " + (at + 1) + " of " + pictures.size());
                t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (at < pictures.size()) show(at); } });
                Images.show(t, Images.TILE, pictures.get(at));
            }
            return row;
        }
    }
}
