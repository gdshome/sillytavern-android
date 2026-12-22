package app.taproom;

import android.app.Activity;
import android.content.Intent;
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
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.taproom.core.Chat;
import app.taproom.core.J;
import app.taproom.core.StClient;

/** The character list and the recent chats. */
public class MainActivity extends Activity {
    private static final class Item { String avatar, name, line, file = ""; long time; boolean favourite; }

    private final List<Item> characters = new ArrayList<Item>(), recent = new ArrayList<Item>(), shown = new ArrayList<Item>();
    private final Items adapter = new Items();
    private boolean showRecent, loading;
    private EditText search;
    private TextView tabAll, tabRecent, notice, action;
    private View noticeBox;
    private ProgressBar progress;
    private ListView list;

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
        top.setPadding(side, Ui.dp(this, 8), Ui.dp(this, 4), 0);
        top.addView(Ui.title(this, "Taproom", 26), Ui.grow(Ui.WRAP));
        final ImageButton more = Ui.icon(this, R.drawable.ic_more, "More options", Ui.TEXT);
        more.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { menu(more); } });
        top.addView(more);
        page.addView(top);

        search = Ui.field(this, "Search characters", InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        LinearLayout.LayoutParams sp = Ui.size(Ui.FILL, Ui.WRAP);
        sp.setMargins(side, Ui.dp(this, 8), side, Ui.dp(this, 8));
        page.addView(search, sp);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) { filter(); }
        });

        LinearLayout tabs = Ui.row(this);
        tabs.setPadding(side, 0, side, 0);
        tabAll = tab(tabs, "Characters", false);
        tabRecent = tab(tabs, "Recent chats", true);
        page.addView(tabs);

        FrameLayout body = new FrameLayout(this);
        list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int i, long id) {
                Item it = shown.get(i);
                Ui.hideKeyboard(MainActivity.this);
                startActivity(new Intent(MainActivity.this, ChatActivity.class).putExtra("avatar", it.avatar).putExtra("name", it.name).putExtra("file", it.file));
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
        body.addView(box, new FrameLayout.LayoutParams(Ui.FILL, Ui.WRAP));
        page.addView(body, new LinearLayout.LayoutParams(Ui.FILL, 0, 1));
        setContentView(page);
        list.requestFocus();

        String crash = App.notes().getString("crash", "");
        if (!crash.isEmpty()) Crash.offer(this, crash);
        tabs();
        load(true);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (list != null && i.getBooleanExtra("reload", false)) { characters.clear(); recent.clear(); load(true); }
    }

    @Override protected void onRestart() { super.onRestart(); if (list != null) load(false); }

    private TextView tab(LinearLayout to, String label, final boolean forRecent) {
        TextView t = Ui.text(this, label, 15, Ui.TEXT);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(Ui.dp(this, 48));
        t.setPadding(0, 0, Ui.dp(this, 24), 0);
        t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { showRecent = forRecent; tabs(); filter(); list.setSelection(0); } });
        to.addView(t);
        return t;
    }

    private void tabs() {
        tabAll.setTextColor(showRecent ? Ui.MUTED : Ui.BRASS);
        tabRecent.setTextColor(showRecent ? Ui.BRASS : Ui.MUTED);
        tabAll.setSelected(!showRecent);
        tabRecent.setSelected(showRecent);
        search.setHint(showRecent ? "Search recent chats" : "Search characters");
    }

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add(Menu.NONE, 1, 1, "Refresh");
        m.getMenu().add(Menu.NONE, 2, 2, "Connection settings");
        m.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(MenuItem i) {
                if (i.getItemId() == 1) { Images.clear(); load(true); } else startActivity(new Intent(MainActivity.this, ConnectActivity.class));
                return true;
            }
        });
        m.show();
    }

    private void load(final boolean visible) {
        if (loading) return;
        loading = true;
        if (visible) { noticeBox.setVisibility(View.GONE); progress.setVisibility(characters.isEmpty() ? View.VISIBLE : View.GONE); }
        final StClient client = App.client();
        App.IO.execute(new Runnable() {
            @Override public void run() {
                final List<Item> all = new ArrayList<Item>(), chats = new ArrayList<Item>();
                String problem = null;
                try {
                    Map<String, String> names = new HashMap<String, String>();
                    for (JSONObject c : J.objects(client.postArray("/api/characters/all", new JSONObject()))) {
                        Item i = new Item();
                        i.avatar = J.str(c, "avatar");
                        i.name = J.str(c, "name");
                        i.line = one(first(J.str(J.obj(c, "data"), "creator_notes"), J.str(c, "creatorcomment"), J.str(c, "description")));
                        i.favourite = J.bool(c, "fav", false);
                        names.put(i.avatar, i.name);
                        all.add(i);
                    }
                    Collections.sort(all, new Comparator<Item>() {
                        @Override public int compare(Item a, Item b) { return a.favourite != b.favourite ? a.favourite ? -1 : 1 : a.name.compareToIgnoreCase(b.name); }
                    });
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
                } catch (IOException e) {
                    problem = Ui.message(e);
                } catch (RuntimeException e) {
                    problem = "The list couldn't be read (" + e + ").";
                }
                final String failed = problem;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        if (isDestroyed()) return;
                        progress.setVisibility(View.GONE);
                        // Settings may have been changed to another server while this was loading.
                        if (client != App.client()) { load(true); return; }
                        if (failed == null) {
                            Images.retry();
                            characters.clear(); characters.addAll(all);
                            recent.clear(); recent.addAll(chats);
                            filter();
                        } else if (visible || characters.isEmpty()) {
                            if (!characters.isEmpty()) android.widget.Toast.makeText(MainActivity.this, failed, android.widget.Toast.LENGTH_LONG).show();
                            else say(failed, true);
                        }
                    }
                });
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
        for (Item i : showRecent ? recent : characters) if (q.isEmpty() || i.name.toLowerCase(Locale.getDefault()).contains(q) || showRecent && i.line.toLowerCase(Locale.getDefault()).contains(q)) shown.add(i);
        adapter.notifyDataSetChanged();
        noticeBox.setVisibility(View.GONE);
        if (!shown.isEmpty() || loading) return;
        if (!q.isEmpty()) say("Nothing matches “" + search.getText().toString().trim() + "”.", false);
        else say(showRecent ? "No chats yet. Pick a character to start one." : "No characters on this server yet. Import one in SillyTavern, then refresh.", !showRecent);
    }

    private static final class Holder { ImageView image; TextView name, line, time; }

    private final class Items extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }

        @Override public Object getItem(int i) { return shown.get(i); }

        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View old, ViewGroup parent) {
            Holder h;
            if (old == null) {
                MainActivity c = MainActivity.this;
                LinearLayout r = Ui.row(c);
                r.setPadding(Ui.dp(c, 16), Ui.dp(c, 8), Ui.dp(c, 16), Ui.dp(c, 8));
                h = new Holder();
                h.image = Ui.portrait(c, 48, 64);
                r.addView(h.image);
                LinearLayout words = Ui.column(c);
                words.setPadding(Ui.dp(c, 14), 0, 0, 0);
                LinearLayout head = Ui.row(c);
                h.name = Ui.title(c, "", 18);
                h.name.setSingleLine(true);
                h.name.setEllipsize(TextUtils.TruncateAt.END);
                head.addView(h.name, Ui.grow(Ui.WRAP));
                h.time = Ui.text(c, "", 13, Ui.MUTED);
                h.time.setPadding(Ui.dp(c, 8), 0, 0, 0);
                head.addView(h.time);
                words.addView(head, Ui.size(Ui.FILL, Ui.WRAP));
                h.line = Ui.text(c, "", 14, Ui.MUTED);
                h.line.setMaxLines(2);
                h.line.setEllipsize(TextUtils.TruncateAt.END);
                words.addView(h.line);
                r.addView(words, Ui.grow(Ui.WRAP));
                r.setTag(h);
                old = r;
            }
            h = (Holder) old.getTag();
            Item it = shown.get(i);
            h.name.setText(it.favourite ? it.name + "  ★" : it.name);
            h.line.setText(it.line);
            h.line.setVisibility(it.line.isEmpty() ? View.GONE : View.VISIBLE);
            h.time.setText(it.time > 0 ? DateUtils.getRelativeTimeSpanString(it.time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_ALL) : "");
            Images.show(h.image, "avatar", it.avatar);
            return old;
        }
    }
}
