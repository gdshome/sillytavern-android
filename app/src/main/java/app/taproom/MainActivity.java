package app.taproom;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.taproom.core.Arrivals;
import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.Setup;
import app.taproom.core.StClient;
import app.taproom.core.StException;
import app.taproom.core.Tags;

/** The character list and the recent chats. */
public class MainActivity extends Activity {
    private static final class Item {
        String avatar, name, line, file = "";
        long time, added, chatted;
        boolean favourite, tagged;
        Set<String> tags = new HashSet<String>();
    }

    private static final String ALL = "", FAVOURITES = "*", NEW = "+";

    private final List<Item> characters = new ArrayList<Item>(), recent = new ArrayList<Item>(), shown = new ArrayList<Item>();
    /** The person's own SillyTavern tags that are in use, id and name. */
    private final List<String[]> tags = new ArrayList<String[]>();
    private final Items adapter = new Items();
    private final Cards cards = new Cards();
    private String tag = ALL;
    private boolean showRecent, loading;
    private EditText search;
    private TextView heading, navAll, navRecent, notice, action;
    private LinearLayout tabs;
    private View noticeBox, tabStrip;
    private ProgressBar progress;
    /** The characters as rows of cards, below the way back into the last chat. */
    private ListView grid;
    private ListView list;
    private ImageButton order;
    private View resume;
    private Holder last;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (App.vault().get("address").isEmpty()) {
            startActivity(new Intent(this, ConnectActivity.class));
            finish();
            return;
        }
        int side = Ui.dp(this, 16);
        LinearLayout page = Ui.column(this);
        LinearLayout top = Ui.row(this);
        top.setPadding(side, Ui.dp(this, 4), Ui.dp(this, 4), 0);
        heading = Ui.title(this, "", 24);
        top.addView(heading, Ui.grow(Ui.WRAP));
        ImageButton find = Ui.icon(this, R.drawable.ic_search, "Search", Ui.TEXT);
        find.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (search.getVisibility() == View.VISIBLE) closeSearch(); else openSearch(); } });
        top.addView(find);
        order = Ui.icon(this, R.drawable.ic_sort, "Sort characters", Ui.TEXT);
        order.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { order(); } });
        top.addView(order);
        final ImageButton more = Ui.icon(this, R.drawable.ic_more, "More options", Ui.TEXT);
        more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { menu(more); } });
        top.addView(more);
        page.addView(top);

        search = Ui.field(this, "", InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setVisibility(View.GONE);
        LinearLayout.LayoutParams sp = Ui.size(Ui.FILL, Ui.WRAP);
        sp.setMargins(side, Ui.dp(this, 4), side, Ui.dp(this, 4));
        page.addView(search, sp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { filter(); }
        });

        tabs = Ui.row(this);
        tabs.setPadding(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.addView(tabs);
        tabStrip = strip;
        page.addView(strip);

        FrameLayout body = new FrameLayout(this);
        AdapterView.OnItemClickListener open = new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                if (i >= shown.size()) return;
                Ui.hideKeyboard(MainActivity.this);
                chat(shown.get(i));
            }
        };
        grid = new ListView(this);
        grid.setDivider(null);
        grid.setPadding(Ui.dp(this, 7), Ui.dp(this, 4), Ui.dp(this, 7), side);
        grid.setClipToPadding(false);
        grid.setSelector(android.R.color.transparent);
        FrameLayout head = new FrameLayout(this);
        resume = resume();
        head.addView(resume);
        grid.addHeaderView(head, null, false);
        body.addView(grid, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        list = new ListView(this);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 4), 0, side);
        list.setOnItemClickListener(open);
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int i, long id) {
                if (i >= shown.size()) return false;
                ChatFiles.menu(MainActivity.this, shown.get(i).avatar, shown.get(i).file, new ChatFiles.Done() { @Override public void changed(String name) { load(false); } });
                return true;
            }
        });
        body.addView(list, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
        progress = new ProgressBar(this);
        body.addView(progress, new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER));
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(Ui.dp(this, 32), Ui.dp(this, 48), Ui.dp(this, 32), 0);
        notice = Ui.text(this, "", 16, Ui.MUTED);
        notice.setGravity(Gravity.CENTER);
        box.addView(notice);
        action = Ui.button(this, "Try again", false);
        LinearLayout.LayoutParams ap = Ui.size(Ui.WRAP, Ui.WRAP);
        ap.topMargin = side;
        box.addView(action, ap);
        action.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(true); } });
        noticeBox = box;
        box.setVisibility(View.GONE);
        body.addView(box, new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP));
        page.addView(body, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));

        LinearLayout nav = Ui.row(this);
        nav.setBackgroundColor(Ui.SURFACE);
        navAll = nav(nav, "Characters", R.drawable.ic_cards, false);
        navRecent = nav(nav, "Chats", R.drawable.ic_chat, true);
        page.addView(nav);
        setContentView(page);

        String crash = App.notes().getString("crash", "");
        if (!crash.isEmpty()) Crash.offer(this, crash);
        section(false);
        saved();
        load(true);
    }

    // ---- The copy on this phone ----

    private static File shelf(File dir) { return new File(dir, "home.json"); }

    private static JSONArray write(List<Item> items) {
        JSONArray out = new JSONArray();
        for (Item i : items) out.put(J.of("avatar", i.avatar, "name", i.name, "line", i.line, "file", i.file, "time", i.time, "added", i.added, "chatted", i.chatted, "favourite", i.favourite, "tags", new JSONArray(i.tags)));
        return out;
    }

    private static List<Item> read(JSONArray from) {
        List<Item> out = new ArrayList<Item>();
        for (JSONObject o : J.objects(from)) {
            Item i = new Item();
            i.avatar = J.str(o, "avatar");
            i.name = J.str(o, "name");
            i.line = J.str(o, "line");
            i.file = J.str(o, "file");
            i.time = o.optLong("time");
            i.added = o.optLong("added");
            i.chatted = o.optLong("chatted");
            i.favourite = J.bool(o, "favourite", false);
            i.tags.addAll(J.strings(J.arr(o, "tags")));
            out.add(i);
        }
        return out;
    }

    /** Shows the lists from last time until the server has answered. */
    private void saved() {
        String text = Shelf.read(shelf(Images.folder()));
        if (text == null) return;
        try {
            JSONObject o = new JSONObject(text);
            List<String[]> used = new ArrayList<String[]>();
            JSONArray t = J.arr(o, "tags");
            for (int i = 0; i < t.length(); i++) used.add(new String[]{t.getJSONArray(i).getString(0), t.getJSONArray(i).getString(1)});
            take(read(J.arr(o, "characters")), read(J.arr(o, "chats")), used, Long.MIN_VALUE);
        } catch (JSONException ignored) { }
    }

    private void take(List<Item> all, List<Item> chats, List<String[]> used, long asked) {
        characters.clear(); characters.addAll(all);
        for (Item i : characters) i.favourite = Favourites.now(i.avatar, i.favourite, asked);
        sort();
        recent.clear(); recent.addAll(chats);
        Set<String> ids = newTags(used);
        for (Item i : characters) i.tagged = !Collections.disjoint(i.tags, ids);
        tags.clear();
        // The tab for new characters shows the tag "New" too.
        for (String[] t : used) if (!ids.contains(t[0])) tags.add(t);
        tabs();
        filter();
    }

    // ---- Adding characters ----

    private static final int IMPORT = 9;
    private boolean importing;

    private void choose() {
        if (importing) { Toast.makeText(this, "Wait until the last import is finished.", Toast.LENGTH_SHORT).show(); return; }
        // Phones don't know the types of card files, so all files are offered.
        Intent i = new Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(i, IMPORT); } catch (ActivityNotFoundException e) { Toast.makeText(this, "This phone has no app for choosing files.", Toast.LENGTH_LONG).show(); }
    }

    private void add(Intent data) {
        final List<Uri> all = new ArrayList<Uri>();
        ClipData many = data.getClipData();
        if (many != null) for (int i = 0; i < many.getItemCount(); i++) { if (many.getItemAt(i).getUri() != null) all.add(many.getItemAt(i).getUri()); }
        else if (data.getData() != null) all.add(data.getData());
        if (all.isEmpty()) return;
        importing = true;
        Toast.makeText(this, all.size() == 1 ? "Importing…" : "Importing " + all.size() + " files…", Toast.LENGTH_SHORT).show();
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                final StringBuilder failed = new StringBuilder();
                final List<String> books = new ArrayList<String>(), owners = new ArrayList<String>();
                String avatar = "", name = "";
                int done = 0;
                try {
                    Setup s = Setup.load(client, Switcher.choices());
                    for (Uri u : all) {
                        String title = CardFile.name(u);
                        File f = null;
                        try {
                            f = Photos.copy(u);
                            String format = f == null ? "" : CardFile.format(f, title);
                            if (format.isEmpty()) throw new StException("This isn't a character card. Cards are PNG, JSON, YAML, CHARX or BYAF files.");
                            avatar = Chat.importCard(client, s, f, format);
                            done++;
                            JSONObject c = Chat.character(client, avatar);
                            name = J.str(c, "name");
                            if (Chat.bookWaits(c)) { books.add(name); owners.add(avatar); }
                        } catch (IOException e) {
                            failed.append(failed.length() > 0 ? "\n\n" : "").append(title.isEmpty() ? "" : title + ": ").append(Ui.message(e));
                        } finally { if (f != null) f.delete(); }
                    }
                } catch (IOException e) { failed.append(Ui.message(e)); } catch (RuntimeException e) { failed.append("A file couldn't be read."); }
                final int count = done;
                final String only = avatar, called = name;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        importing = false;
                        String text = count == 0 ? "" : count == 1 ? (called.isEmpty() ? "The character" : called) + " was added." : count + " characters were added.";
                        if (failed.length() > 0) text += (text.isEmpty() ? "" : "\n\n") + failed;
                        if (!books.isEmpty()) text += "\n\n" + (books.size() == 1 ? books.get(0) + "'s card brings" : "These cards bring") + " a lorebook" + (books.size() == 1 ? "" : ": " + android.text.TextUtils.join(", ", books)) + ". Do you want to set " + (books.size() == 1 ? "it" : "them") + " up? You can also do it later on the edit screen.";
                        if (isDestroyed()) { Toast.makeText(App.context(), text, Toast.LENGTH_LONG).show(); return; }
                        if (count > 0) load(false);
                        AlertDialog.Builder b = new AlertDialog.Builder(MainActivity.this).setMessage(text).setPositiveButton(count == 1 && !called.isEmpty() ? "Open" : "OK", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                if (count == 1 && !called.isEmpty()) startActivity(new Intent(MainActivity.this, CharacterActivity.class).putExtra("avatar", only).putExtra("name", called));
                            }
                        });
                        if (count == 1 && !called.isEmpty()) b.setNegativeButton("Close", null);
                        if (!owners.isEmpty()) b.setNeutralButton(owners.size() == 1 ? "Set up lorebook" : "Set up lorebooks", new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface d, int w) {
                                Lorebooks.start(MainActivity.this, new Lorebooks.Work() {
                                    @Override void run(StClient c) throws IOException { for (String o : owners) app.taproom.core.Books.unpack(c, Chat.character(c, o)); }
                                    @Override void done() { Toast.makeText(MainActivity.this, owners.size() == 1 ? "The lorebook is ready." : "The lorebooks are ready.", Toast.LENGTH_SHORT).show(); }
                                });
                            }
                        });
                        b.show();
                    }
                });
            }
        });
    }

    private void chat(Item it) { startActivity(new Intent(this, ChatActivity.class).putExtra("avatar", it.avatar).putExtra("name", it.name).putExtra("file", it.file)); }

    private void page(Item it) {
        Ui.hideKeyboard(this);
        startActivity(new Intent(this, CharacterActivity.class).putExtra("avatar", it.avatar).putExtra("name", it.name));
    }

    /** The last chat, one tap away. */
    private View resume() {
        last = new Holder();
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        r.setBackground(Ui.press(this, Ui.round(this, Ui.RAISED, 14), 14));
        last.image = Ui.picture(this, 52, 52, 26);
        r.addView(last.image);
        LinearLayout words = Ui.column(this);
        words.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        last.time = Ui.text(this, "", 12, Ui.ACCENT);
        words.addView(last.time);
        last.name = Ui.title(this, "", 16);
        last.name.setSingleLine(true);
        last.name.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(last.name);
        last.line = Ui.text(this, "", 13, Ui.MUTED);
        last.line.setSingleLine(true);
        last.line.setEllipsize(TextUtils.TruncateAt.END);
        words.addView(last.line);
        r.addView(words, Ui.grow(Ui.WRAP));
        ImageView go = new ImageView(this);
        go.setImageResource(R.drawable.ic_right);
        go.setColorFilter(Ui.ACCENT);
        r.addView(go);
        r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (!recent.isEmpty()) chat(recent.get(0)); } });
        r.setVisibility(View.GONE);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP);
        p.setMargins(Ui.dp(this, 5), Ui.dp(this, 2), Ui.dp(this, 5), Ui.dp(this, 8));
        r.setLayoutParams(p);
        return r;
    }

    private static String ago(long t) { return DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_ALL).toString(); }

    // ---- Order and favourites ----

    private static final String NAME = "name", CHATTED = "chatted", ADDED = "added";

    private static boolean favouritesFirst() { return App.notes().getBoolean("favouritesFirst", true); }

    private void order() {
        List<Picker.Option> all = new ArrayList<Picker.Option>();
        all.add(new Picker.Option(NAME, "Name", ""));
        all.add(new Picker.Option(CHATTED, "Last chat", "The ones you talked to most recently come first"));
        all.add(new Picker.Option(ADDED, "Newest", "Added or changed most recently"));
        all.add(new Picker.Option("", favouritesFirst() ? "Stop keeping favourites at the top" : "Keep favourites at the top", ""));
        new Picker(this, "Sort characters by", App.notes().getString("order", NAME), false, new Picker.Chosen() {
            @Override public void on(Picker.Option o) {
                if (o.value.isEmpty()) App.notes().edit().putBoolean("favouritesFirst", !favouritesFirst()).apply(); else App.notes().edit().putString("order", o.value).apply();
                sort();
                filter();
                grid.setSelection(0);
            }
        }).show().fill(all, "");
    }

    private void sort() {
        final String by = App.notes().getString("order", NAME);
        final boolean first = favouritesFirst();
        Collections.sort(characters, new Comparator<Item>() {
            @Override public int compare(Item a, Item b) {
                if (first && a.favourite != b.favourite) return a.favourite ? -1 : 1;
                long x = by.equals(CHATTED) ? a.chatted : by.equals(ADDED) ? a.added : 0, y = by.equals(CHATTED) ? b.chatted : by.equals(ADDED) ? b.added : 0;
                return x != y ? x < y ? 1 : -1 : a.name.compareToIgnoreCase(b.name);
            }
        });
    }

    /** The card keeps its place until the list is loaded again, so that it doesn't jump away from the finger. */
    private void favourite(final Item it) {
        it.favourite = !it.favourite;
        Favourites.set(it.avatar, it.favourite, new Runnable() {
            @Override public void run() {
                if (isDestroyed()) return;
                for (Item i : characters) if (i.avatar.equals(it.avatar)) i.favourite = !it.favourite;
                tabs();
                filter();
            }
        });
        tabs();
        filter();
    }

    private int columns() { return Math.max(2, getResources().getConfiguration().screenWidthDp / 190); }

    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); cards.notifyDataSetChanged(); }

    @Override public void onBackPressed() { if (search != null && search.getVisibility() == View.VISIBLE) closeSearch(); else super.onBackPressed(); }

    private void openSearch() {
        search.setVisibility(View.VISIBLE);
        search.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(search, 0);
    }

    private void closeSearch() { Ui.hideKeyboard(this); search.setText(""); search.setVisibility(View.GONE); }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (list != null && i.getBooleanExtra("reload", false)) { characters.clear(); recent.clear(); load(true); }
    }

    @Override protected void onRestart() { super.onRestart(); Lock.shield(this); if (list == null) return; if (!characters.isEmpty()) { tabs(); filter(); } load(false); }

    private TextView nav(LinearLayout to, String label, int icon, final boolean forRecent) {
        TextView t = Ui.text(this, label, 12, Ui.MUTED);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        t.setCompoundDrawablePadding(Ui.dp(this, 2));
        t.setCompoundDrawablesWithIntrinsicBounds(null, getDrawable(icon).mutate(), null, null);
        t.setBackground(Ui.press(this, null, 0));
        t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { if (showRecent != forRecent) section(forRecent); } });
        to.addView(t, Ui.grow(Ui.WRAP));
        return t;
    }

    private void section(boolean forRecent) {
        showRecent = forRecent;
        for (TextView t : new TextView[]{navAll, navRecent}) {
            boolean on = (t == navRecent) == forRecent;
            t.setSelected(on);
            t.setTextColor(on ? Ui.ACCENT : Ui.MUTED);
            t.getCompoundDrawables()[1].setColorFilter(on ? Ui.ACCENT : Ui.MUTED, PorterDuff.Mode.SRC_IN);
        }
        heading.setText(forRecent ? "Chats" : "Taproom");
        search.setHint(forRecent ? "Search chats" : "Search characters");
        grid.setVisibility(forRecent ? View.GONE : View.VISIBLE);
        list.setVisibility(forRecent ? View.VISIBLE : View.GONE);
        grid.setAdapter(forRecent ? null : cards);
        order.setVisibility(forRecent ? View.GONE : View.VISIBLE);
        list.setAdapter(forRecent ? adapter : null);
        tabs();
        filter();
    }

    /** Tabs for everything, favourites and the person's own tags. With only one there is nothing to choose. */
    private void tabs() {
        List<String[]> all = new ArrayList<String[]>();
        all.add(new String[]{ALL, "All"});
        int fresh = 0;
        for (Item i : characters) if (fresh(i)) fresh++;
        if (fresh > 0) all.add(new String[]{NEW, "New (" + fresh + ")"});
        for (Item i : characters) if (i.favourite) { all.add(new String[]{FAVOURITES, "Favourites"}); break; }
        all.addAll(tags);
        boolean known = false;
        for (String[] t : all) if (t[0].equals(tag)) known = true;
        if (!known) tag = ALL;
        tabs.removeAllViews();
        for (final String[] t : all) {
            boolean on = t[0].equals(tag);
            TextView v = Ui.text(this, t[1], on ? 17 : 15, on ? Ui.TEXT : Ui.MUTED);
            v.setTypeface(Typeface.create("sans-serif", on ? Typeface.BOLD : Typeface.NORMAL));
            v.setGravity(Gravity.CENTER);
            v.setMinHeight(Ui.dp(this, 48));
            v.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
            v.setSelected(on);
            v.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View w) { tag = t[0]; tabs(); filter(); grid.setSelection(0); } });
            tabs.addView(v);
        }
        tabStrip.setVisibility(showRecent || all.size() < 2 ? View.GONE : View.VISIBLE);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) { if (code == IMPORT && result == RESULT_OK && data != null) add(data); else super.onActivityResult(code, result, data); }

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(Menu.NONE, 1, 1, "Refresh");
        m.getMenu().add(Menu.NONE, 2, 2, "Import characters");
        if (News.count() > 0) m.getMenu().add(Menu.NONE, 4, 2, "Mark all as seen");
        m.getMenu().add(Menu.NONE, 3, 3, "Settings");
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(MenuItem i) {
                if (i.getItemId() == 1) { Images.forget(); load(true); } else if (i.getItemId() == 2) choose(); else if (i.getItemId() == 4) { News.allSeen(); tabs(); filter(); } else startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                return true;
            }
        });
        m.show();
    }

    /** A load that was asked for while another one was running. */
    private boolean again;

    private void load(final boolean visible) {
        if (loading) { again = true; return; }
        loading = true;
        if (visible) { noticeBox.setVisibility(View.GONE); progress.setVisibility(characters.isEmpty() ? View.VISIBLE : View.GONE); }
        final StClient client = App.client();
        final long asked = System.nanoTime();
        final File dir = Images.folder();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                final List<Item> all = new ArrayList<Item>(), chats = new ArrayList<Item>();
                final List<String[]> used = new ArrayList<String[]>();
                String problem = null;
                boolean read = false;
                try {
                    Map<String, String> names = new HashMap<String, String>();
                    List<JSONObject> cards = J.objects(client.postArray("/api/characters/all", new JSONObject()));
                    if (client == App.client()) Images.note(cards);
                    for (JSONObject c : cards) {
                        Item i = new Item();
                        i.avatar = J.str(c, "avatar");
                        i.name = J.str(c, "name");
                        i.line = one(first(J.str(J.obj(c, "data"), "creator_notes"), J.str(c, "creatorcomment"), J.str(c, "description")));
                        i.favourite = J.bool(c, "fav", false);
                        i.added = (long) J.num(c, "date_added", 0);
                        i.chatted = (long) J.num(c, "date_last_chat", 0);
                        names.put(i.avatar, i.name);
                        all.add(i);
                    }
                    try {
                        JSONObject root = Setup.load(client, new JSONObject()).root, map = J.obj(root, "tag_map");
                        Set<String> inUse = new HashSet<String>();
                        for (Item i : all) { i.tags.addAll(J.strings(J.arr(map, i.avatar))); inUse.addAll(i.tags); }
                        for (JSONObject t : J.objects(J.arr(root, "tags"))) if (inUse.contains(J.str(t, "id"))) used.add(new String[]{J.str(t, "id"), J.str(t, "name")});
                        read = true;
                    } catch (IOException ignored) {
                        // The characters are still useful without their tags.
                    }
                    for (JSONObject c : J.objects(client.postArray("/api/chats/recent", J.of("max", 60)))) {
                        String avatar = J.str(c, "avatar");
                        if (!names.containsKey(avatar)) continue;
                        Item i = new Item();
                        i.avatar = avatar;
                        i.name = names.get(avatar);
                        i.file = J.str(c, "file_name");
                        i.line = one(J.str(c, "mes"));
                        i.time = Chat.when(c.opt("last_mes"));
                        chats.add(i);
                    }
                    // The server goes by when the file changed, which isn't always when somebody last wrote.
                    Collections.sort(chats, new Comparator<Item>() { @Override public int compare(Item a, Item b) { return a.time < b.time ? 1 : a.time == b.time ? 0 : -1; } });
                    if (client == App.client() && dir.equals(Images.folder())) {
                        JSONArray t = new JSONArray();
                        for (String[] x : used) t.put(new JSONArray(java.util.Arrays.asList(x)));
                        Shelf.write(shelf(dir), J.of("characters", write(all), "chats", write(chats), "tags", t).toString());
                    }
                } catch (IOException e) {
                    problem = Ui.message(e);
                } catch (RuntimeException e) {
                    problem = "The list couldn't be read (" + e + ").";
                }
                final String failed = problem;
                final boolean tagsRead = read;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        if (isDestroyed()) return;
                        progress.setVisibility(View.GONE);
                        // Settings may have been changed to another server while this was loading.
                        if (client != App.client()) { again = false; load(true); return; }
                        if (failed == null) {
                            Images.retry();
                            news(all);
                            if (tagsRead) expire(client, all, used);
                            take(all, chats, used, asked);
                        } else if (visible || characters.isEmpty()) {
                            if (!characters.isEmpty()) Toast.makeText(MainActivity.this, "These are the lists saved on this phone. " + failed, Toast.LENGTH_LONG).show();
                            else say(failed, true);
                        }
                        if (again) { again = false; load(false); }
                    }
                });
            }
        });
    }

    /** Notices the characters that weren't there before. */
    private void news(List<Item> all) {
        List<String> before = new ArrayList<String>(), now = new ArrayList<String>(), chatted = new ArrayList<String>();
        for (Item i : characters) before.add(i.avatar);
        for (Item i : all) { now.add(i.avatar); if (i.chatted > 0) chatted.add(i.avatar); }
        News.update(before, now, chatted);
    }

    private static Set<String> newTags(List<String[]> tags) {
        Set<String> ids = new HashSet<String>();
        for (String[] t : tags) if (Arrivals.isTag(t[1])) ids.add(t[0]);
        return ids;
    }

    private boolean fresh(Item i) { return i.tagged || News.is(i.avatar); }

    private static boolean expiring;

    /** Takes the tag "New" away from characters that have had it for a week. If that fails, the next look tries again. */
    private void expire(final StClient client, List<Item> all, List<String[]> used) {
        Set<String> ids = newTags(used);
        List<String> have = new ArrayList<String>();
        for (Item i : all) if (!Collections.disjoint(i.tags, ids)) have.add(i.avatar);
        final List<String> due = News.tagged(have);
        if (due.isEmpty()) return;
        for (Item i : all) if (due.contains(i.avatar)) i.tags.removeAll(ids);
        if (expiring) return;
        expiring = true;
        App.IO.execute(new Runnable() {
            @Override public void run() {
                try { Tags.remove(client, Arrivals.TAG, due); } catch (IOException ignored) { } catch (RuntimeException ignored) { }
                App.MAIN.post(new Runnable() { @Override public void run() { expiring = false; } });
            }
        });
    }

    private static String first(String... s) { for (String x : s) if (!x.trim().isEmpty()) return x; return ""; }

    /** Makes a plain single line for the list. */
    private static String one(String s) {
        if (s.length() > 400) s = s.substring(0, 400);
        return s.replaceAll("<[^>]*>", " ").replaceAll("[*#`\\s]+", " ").trim();
    }

    private void say(String text, boolean retry) {
        notice.setText(text);
        action.setVisibility(retry ? View.VISIBLE : View.GONE);
        noticeBox.setVisibility(View.VISIBLE);
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.getDefault());
        shown.clear();
        for (Item i : showRecent ? recent : characters) {
            if (!showRecent && !tag.equals(ALL) && !(tag.equals(FAVOURITES) ? i.favourite : tag.equals(NEW) ? fresh(i) : i.tags.contains(tag))) continue;
            if (q.isEmpty() || i.name.toLowerCase(Locale.getDefault()).contains(q) || showRecent && i.line.toLowerCase(Locale.getDefault()).contains(q)) shown.add(i);
        }
        adapter.notifyDataSetChanged();
        cards.notifyDataSetChanged();
        boolean back = !showRecent && q.isEmpty() && tag.equals(ALL) && !recent.isEmpty();
        resume.setVisibility(back ? View.VISIBLE : View.GONE);
        if (back) {
            Item it = recent.get(0);
            last.name.setText(it.name);
            last.time.setText(it.time > 0 ? "Continue · " + ago(it.time) : "Continue");
            last.line.setText(it.line);
            last.line.setVisibility(it.line.isEmpty() ? View.GONE : View.VISIBLE);
            Images.show(last.image, Images.SMALL, it.avatar);
        }
        noticeBox.setVisibility(View.GONE);
        if (!shown.isEmpty() || loading) return;
        if (!q.isEmpty()) say("Nothing matches “" + search.getText().toString().trim() + "”.", false);
        else say(showRecent ? "No chats yet. Pick a character to start one." : "No characters on this server yet. Import one from the menu above.", !showRecent);
    }

    private static final class Holder { ImageView image; TextView name, line, time, chat; ImageButton star; View fresh, ring; }

    /** A picture card that is half as tall again as it is wide, like character cards. */
    private static final class Card extends FrameLayout {
        Card(Context c) { super(c); }

        @Override protected void onMeasure(int w, int h) { super.onMeasure(w, MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) * 3 / 2, MeasureSpec.EXACTLY)); }
    }

    /** Rows of cards. A grid view can't have the last chat above it. */
    private final class Cards extends BaseAdapter {
        @Override public int getCount() { return (shown.size() + columns() - 1) / columns(); }

        @Override public Object getItem(int i) { return i; }

        @Override public long getItemId(int i) { return i; }

        @Override public boolean areAllItemsEnabled() { return false; }

        @Override public boolean isEnabled(int i) { return false; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            int n = columns(), gap = Ui.dp(MainActivity.this, 5);
            LinearLayout row = (LinearLayout) old;
            if (row == null || row.getChildCount() != n) {
                row = Ui.row(MainActivity.this);
                for (int k = 0; k < n; k++) {
                    LinearLayout.LayoutParams p = Ui.grow(Ui.WRAP);
                    p.setMargins(gap, gap, gap, gap);
                    row.addView(card(), p);
                }
            }
            for (int k = 0; k < n; k++) {
                View v = row.getChildAt(k);
                int at = i * n + k;
                v.setVisibility(at < shown.size() ? View.VISIBLE : View.INVISIBLE);
                if (at < shown.size()) fill((Holder) v.getTag(), shown.get(at));
            }
            return row;
        }

        private void fill(Holder h, final Item it) {
            h.name.setText(it.name);
            h.line.setText(it.line);
            h.line.setVisibility(it.line.isEmpty() ? View.GONE : View.VISIBLE);
            h.chat.setContentDescription("Chat with " + it.name);
            h.chat.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { Ui.hideKeyboard(MainActivity.this); chat(it); } });
            boolean fresh = fresh(it);
            h.fresh.setVisibility(fresh ? View.VISIBLE : View.GONE);
            h.ring.setVisibility(fresh ? View.VISIBLE : View.GONE);
            Favourites.star(h.star, it.name, it.favourite);
            h.star.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { favourite(it); } });
            ((View) h.image.getParent()).setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { page(it); } });
            Images.show(h.image, Images.FULL, it.avatar);
        }

        private View card() {
            final MainActivity c = MainActivity.this;
            Holder h = new Holder();
            Card f = new Card(c);
            f.setBackground(Ui.round(c, Ui.RAISED, 14));
            f.setClipToOutline(true);
            f.setForeground(Ui.press(c, null, 14));
            h.image = Ui.picture(c, 0, 0, 0);
            f.addView(h.image, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
            LinearLayout words = Ui.column(c);
            words.setPadding(Ui.dp(c, 12), Ui.dp(c, 48), Ui.dp(c, 12), Ui.dp(c, 12));
            words.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00121016, 0xB3121016, 0xF2121016}));
            h.name = Ui.title(c, "", 16);
            h.name.setMaxLines(2);
            h.name.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(h.name);
            h.line = Ui.text(c, "", 12, 0xFFDAD6E4);
            h.line.setMaxLines(2);
            h.line.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(h.line);
            TextView chat = Ui.text(c, "Chat", 13, Ui.GROUND);
            chat.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            chat.setPadding(Ui.dp(c, 18), Ui.dp(c, 8), Ui.dp(c, 18), Ui.dp(c, 8));
            chat.setBackground(Ui.round(c, 0xFFFFFFFF, 18));
            // The card opens the character's page. This goes straight to the chat.
            h.chat = chat;
            LinearLayout.LayoutParams p = Ui.size(Ui.WRAP, Ui.WRAP);
            p.topMargin = Ui.dp(c, 8);
            p.gravity = Gravity.END;
            words.addView(chat, p);
            f.addView(words, new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP, Gravity.BOTTOM));
            h.star = Ui.icon(c, R.drawable.ic_star_off, "", Ui.TEXT);
            h.star.setBackground(Ui.press(c, Ui.round(c, 0x99121016, 22), 22));
            FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(Ui.dp(c, 44), Ui.dp(c, 44), Gravity.TOP | Gravity.END);
            sp.setMargins(0, Ui.dp(c, 6), Ui.dp(c, 6), 0);
            f.addView(h.star, sp);
            TextView fresh = Ui.text(c, "New", 13, Ui.GROUND);
            fresh.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            fresh.setPadding(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 4));
            fresh.setBackground(Ui.round(c, Ui.ACCENT, 14));
            FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP | Gravity.START);
            np.setMargins(Ui.dp(c, 12), Ui.dp(c, 14), 0, 0);
            f.addView(fresh, np);
            h.fresh = fresh;
            h.ring = new View(c);
            GradientDrawable line = new GradientDrawable();
            line.setCornerRadius(Ui.dp(c, 14));
            line.setStroke(Ui.dp(c, 2), Ui.ACCENT);
            h.ring.setBackground(line);
            f.addView(h.ring, new FrameLayout.LayoutParams(Ui.FILL, Ui.FILL));
            f.setTag(h);
            return f;
        }
    }

    /** The chats as a plain list. */
    private final class Items extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }

        @Override public Object getItem(int i) { return shown.get(i); }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            if (old == null) old = row();
            Holder h = (Holder) old.getTag();
            Item it = shown.get(i);
            h.name.setText(it.name);
            h.line.setText(it.line);
            h.line.setVisibility(it.line.isEmpty() ? View.GONE : View.VISIBLE);
            h.time.setText(it.time > 0 ? ago(it.time) : "");
            Images.show(h.image, Images.SMALL, it.avatar);
            return old;
        }

        private View row() {
            MainActivity c = MainActivity.this;
            Holder h = new Holder();
            LinearLayout r = Ui.row(c);
            r.setPadding(Ui.dp(c, 16), Ui.dp(c, 10), Ui.dp(c, 16), Ui.dp(c, 10));
            h.image = Ui.picture(c, 56, 56, 28);
            r.addView(h.image);
            LinearLayout words = Ui.column(c);
            words.setPadding(Ui.dp(c, 14), 0, 0, 0);
            LinearLayout head = Ui.row(c);
            h.name = Ui.title(c, "", 16);
            h.name.setSingleLine(true);
            h.name.setEllipsize(TextUtils.TruncateAt.END);
            head.addView(h.name, Ui.grow(Ui.WRAP));
            h.time = Ui.text(c, "", 12, Ui.MUTED);
            h.time.setPadding(Ui.dp(c, 8), 0, 0, 0);
            head.addView(h.time);
            words.addView(head, Ui.size(Ui.FILL, Ui.WRAP));
            h.line = Ui.text(c, "", 14, Ui.MUTED);
            h.line.setMaxLines(2);
            h.line.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(h.line);
            r.addView(words, Ui.grow(Ui.WRAP));
            r.setTag(h);
            return r;
        }
    }
}
