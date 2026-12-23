package app.taproom;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;

import app.taproom.core.StClient;
import app.taproom.core.StException;

public class ConnectActivity extends Activity {
    private EditText address, account, password, basicUser, basicPassword, accessId, accessSecret, home;
    private LinearLayout signIn, basic, access, near;
    private TextView connect, status, showSignIn, showBasic, showAccess;
    private boolean trying;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Vault v = App.vault();
        int pad = Ui.dp(this, 24), gap = Ui.dp(this, 12);
        LinearLayout page = Ui.column(this);
        page.setPadding(pad, Ui.dp(this, 48), pad, pad);
        page.addView(Ui.title(this, "Connect to SillyTavern", 28));
        TextView intro = Ui.text(this, "Enter the address you open on your computer, with the computer's network IP in place of 127.0.0.1. For Cloudflare, enter your web address.", 16, Ui.MUTED);
        intro.setPadding(0, gap, 0, pad);
        page.addView(intro);

        address = Ui.field(this, "192.168.1.20:8000", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setText(v.get("address"));
        address.setSingleLine(true);
        add(page, "Address", address);

        home = Ui.field(this, "192.168.1.20:8000", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        home.setText(v.get("home"));
        home.setSingleLine(true);
        near = Ui.column(this);
        add(near, "Home Wi-Fi address", home);
        TextView how = Ui.text(this, "Taproom uses this address whenever SillyTavern answers there, and the one above everywhere else.", 14, Ui.MUTED);
        how.setPadding(0, Ui.dp(this, 8), 0, 0);
        near.addView(how);
        section(page, "Use a faster address at home", near, v.get("home").isEmpty());

        account = Ui.field(this, "default-user", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        password = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        account.setText(v.get("account"));
        password.setText(v.secret("password"));
        signIn = Ui.column(this);
        add(signIn, "Account name", account);
        add(signIn, "Password", password);
        showSignIn = section(page, "My server uses accounts", signIn, v.get("account").isEmpty());

        basicUser = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        basicPassword = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        basicUser.setText(v.get("basicUser"));
        basicPassword.setText(v.secret("basicPassword"));
        basic = Ui.column(this);
        add(basic, "Basic auth name", basicUser);
        add(basic, "Basic auth password", basicPassword);
        showBasic = section(page, "My server uses basic auth", basic, v.get("basicUser").isEmpty());

        accessId = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        accessSecret = Ui.field(this, "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        accessId.setText(v.get("accessId"));
        accessSecret.setText(v.secret("accessSecret"));
        access = Ui.column(this);
        add(access, "Service token: Client ID", accessId);
        add(access, "Service token: Client Secret", accessSecret);
        showAccess = section(page, "My server is behind Cloudflare Access", access, v.get("accessId").isEmpty());

        status = Ui.text(this, "", 15, Ui.ERROR);
        status.setPadding(0, gap, 0, gap);
        status.setVisibility(View.GONE);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        page.addView(status);
        connect = Ui.button(this, "Connect", true);
        LinearLayout.LayoutParams p = Ui.size(Ui.FILL, Ui.WRAP);
        p.topMargin = gap;
        page.addView(connect, p);
        connect.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View w) { start(); } });

        TextView test = Ui.button(this, "Test connection", false);
        LinearLayout.LayoutParams tp = Ui.size(Ui.FILL, Ui.WRAP);
        tp.topMargin = gap;
        page.addView(test, tp);
        test.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View w) {
                Ui.hideKeyboard(ConnectActivity.this);
                Tester.run(ConnectActivity.this, value(address), value(home), value(basicUser), basicPassword.getText().toString(), value(account), password.getText().toString(), value(accessId), value(accessSecret));
            }
        });

        final String crash = App.notes().getString("crash", "");
        if (!crash.isEmpty()) Crash.offer(this, crash);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(page);
        setContentView(scroll);
    }

    private static String value(EditText e) { return e.getText().toString().trim(); }

    private void add(LinearLayout to, String label, EditText field) {
        TextView t = Ui.text(this, label, 14, Ui.MUTED);
        t.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 6));
        field.setId(View.generateViewId());
        t.setLabelFor(field.getId());
        to.addView(t);
        to.addView(field, Ui.size(Ui.FILL, Ui.WRAP));
    }

    private TextView section(LinearLayout page, String label, final LinearLayout content, boolean closed) {
        final TextView open = Ui.text(this, label, 16, Ui.ACCENT);
        open.setGravity(android.view.Gravity.CENTER_VERTICAL);
        open.setMinHeight(Ui.dp(this, 48));
        open.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { reveal(open, content); } });
        page.addView(open, Ui.size(Ui.FILL, Ui.WRAP));
        page.addView(content);
        open.setVisibility(closed ? View.VISIBLE : View.GONE);
        content.setVisibility(closed ? View.GONE : View.VISIBLE);
        return open;
    }

    private void reveal(View link, View content) { link.setVisibility(View.GONE); content.setVisibility(View.VISIBLE); }

    private void start() {
        if (trying) return;
        trying = true;
        Ui.hideKeyboard(this);
        connect.setText("Connecting…");
        status.setVisibility(View.GONE);
        final String a = account.getText().toString().trim(), p = password.getText().toString(), bu = basicUser.getText().toString().trim(), bp = basicPassword.getText().toString(), ci = accessId.getText().toString().trim(), cs = accessSecret.getText().toString().trim();
        final StClient client = new StClient(address.getText().toString(), value(home), bu, bp, a, p, ci, cs);
        App.IO.execute(new Runnable() {
            @Override public void run() {
                IOException failed = null;
                try { client.connect(); } catch (IOException e) { failed = e; } catch (RuntimeException e) { failed = new StException("That address can't be used. Check it for typing mistakes."); }
                final IOException e = failed;
                App.MAIN.post(new Runnable() {
                    @Override public void run() {
                        trying = false;
                        if (isDestroyed()) return;
                        connect.setText("Connect");
                        if (e != null) { failed(e); return; }
                        Vault v = App.vault();
                        v.put("address", client.base());
                        v.put("home", client.home());
                        v.put("account", a);
                        v.put("basicUser", bu);
                        v.put("accessId", ci);
                        boolean saved = v.putSecret("password", p) & v.putSecret("basicPassword", bp) & v.putSecret("accessSecret", cs);
                        if (!saved) Toast.makeText(ConnectActivity.this, "This phone couldn't store the password safely, so you'll need to enter it again next time.", Toast.LENGTH_LONG).show();
                        App.use(client);
                        startActivity(new Intent(ConnectActivity.this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("reload", true));
                        finish();
                    }
                });
            }
        });
    }

    private void failed(IOException e) {
        int kind = e instanceof StException ? ((StException) e).kind : 0;
        if (kind == StException.NEED_LOGIN) reveal(showSignIn, signIn);
        if (kind == StException.NEED_BASIC) reveal(showBasic, basic);
        if (kind == StException.NEED_ACCESS) reveal(showAccess, access);
        status.setText(Ui.message(e));
        status.setVisibility(View.VISIBLE);
    }
}
