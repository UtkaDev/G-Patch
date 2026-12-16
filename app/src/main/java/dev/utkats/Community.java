package dev.utkats;

import android.app.Activity;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.*;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textview.MaterialTextView;
import java.io.*;
import java.util.Properties;

final class Community {
    private final Activity host;
    private final Properties config = new Properties();
    private Community(Activity a) {
        host = a;
        try (var in = a.getAssets().open("community.properties")) { config.load(in); }
        catch (IOException ignored) { /* Private contacts are optional. */ }
    }
    static void add(Activity a, LinearLayout content) {
        var ui = new Community(a);
        var row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, ui.dp(8),0,ui.dp(16));
        var testers = ui.button("Тестеры",R.drawable.ic_utkats);
        testers.setIconTint(null);
        try (var in = a.getAssets().open("testers.jpg")) {
            var options = new BitmapFactory.Options();
            options.inSampleSize = 8;
            var bitmap = BitmapFactory.decodeStream(in,null,options);
            if(bitmap!=null) testers.setIcon(new BitmapDrawable(a.getResources(),bitmap));
        } catch(IOException ignored) {}
        testers.setOnClickListener(v -> ui.show());
        var source = ui.button("Исходный код",R.drawable.ic_github);
        source.setOnClickListener(v -> {
            String url = a.getString(R.string.source_url);
            if(url.matches("https://github[.]com/[A-Za-z0-9-]+/[A-Za-z0-9_.-]+/?")) ui.open(url);
            else ui.message("Репозиторий пока не опубликован");
        });
        row.addView(testers);
        var dot = new MaterialTextView(a);
        dot.setText(" · ");
        dot.setTextSize(18);
        row.addView(dot);
        row.addView(source);
        content.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }
    private int dp(int n){return Math.round(host.getResources().getDisplayMetrics().density*n);}
    private MaterialButton button(String text,int icon){
        var b = new MaterialButton(host,null,com.google.android.material.R.attr.borderlessButtonStyle);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setIconResource(icon);
        b.setIconSize(dp(19));
        b.setIconPadding(dp(6));
        b.setMinWidth(0);
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(8),dp(6),dp(8),dp(6));
        return b;
    }
    private void message(String text){Toast.makeText(host,text,Toast.LENGTH_SHORT).show();}
    private void open(String url){
        try {host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));}
        catch(android.content.ActivityNotFoundException e){message("Нет приложения для этой ссылки");}
    }
    private void show(){
        var sheet = new BottomSheetDialog(host);
        var list = new LinearLayout(host);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20),dp(24),dp(20),dp(36));
        var title = new MaterialTextView(host);
        title.setText("Тестеры");
        title.setTextSize(25);
        title.setPadding(dp(8),0,0,dp(16));
        list.addView(title);
        for(String region:new String[]{"IN","CN"}){
            String key = region.toLowerCase(java.util.Locale.ROOT);
            String name = config.getProperty(key+"Name","ColorOS 17 "+region);
            String id = config.getProperty(key+"Id","");
            var row = new MaterialButton(host,null,com.google.android.material.R.attr.materialButtonOutlinedStyle);
            row.setAllCaps(false);
            row.setCornerRadius(dp(22));
            row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            row.setTextAlignment(android.view.View.TEXT_ALIGNMENT_VIEW_START);
            row.setPadding(dp(18),dp(18),dp(18),dp(18));
            row.setIconResource(R.drawable.ic_telegram);
            row.setIconGravity(MaterialButton.ICON_GRAVITY_END);
            row.setIconPadding(dp(14));
            boolean contact = id.matches("[1-9][0-9]{4,18}");
            row.setText(contact ? name+"  ·  Telegram\nТестировщик функций модуля ColorOS 17 "+region : name+" · Контакт не опубликован");
            row.setEnabled(contact);
            row.setOnClickListener(v -> open("tg://user?id="+id));
            list.addView(row,new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,-2));
        }
        sheet.setContentView(list);
        sheet.show();
    }
}
