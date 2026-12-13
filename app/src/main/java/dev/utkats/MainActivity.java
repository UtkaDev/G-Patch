package dev.utkats;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.DynamicColors;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;

public final class MainActivity extends AppCompatActivity {
    private final java.util.Map<String, MaterialSwitch> dockModeSwitches = new java.util.HashMap<>();
    private TextView assistantStatus;
    private TextView phoneAudioStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        DynamicColors.applyToActivityIfAvailable(this);
        super.onCreate(savedInstanceState);
        PatchSettings.migrate(this);
        PatchSettings.grantPhoneAccess(this);
        updateInstalledFont();

        var scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        var content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(24), dp(24), dp(24));
        scroll.addView(content);
        setContentView(scroll);
        ViewCompat.setOnApplyWindowInsetsListener(scroll, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return insets;
        });

        TextView title = label("Utka G-Patch", 36, true);
        content.addView(title);
        content.addView(label("For ColorOS 16+", 15, false));

        var card = new MaterialCardView(this);
        card.setRadius(dp(24));
        card.setStrokeWidth(0);
        card.setCardBackgroundColor(ColorStateList.valueOf(MaterialColors.getColor(
                card, com.google.android.material.R.attr.colorSurfaceContainerHigh)));
        var cardLayout = new LinearLayout(this);
        cardLayout.setOrientation(LinearLayout.VERTICAL);
        cardLayout.setPadding(dp(20), dp(20), dp(20), dp(20));
        card.addView(cardLayout);
        var cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.topMargin = dp(24);
        content.addView(card, cardParams);

        addToggle(cardLayout, "Circle to Search", PatchSettings.CTS);
        addSpaced(cardLayout, label("Удерживайте полоску жестов, чтобы искать по содержимому экрана.", 16, false));
        assistantStatus = label("", 16, true);
        addSpaced(cardLayout, assistantStatus);
        var settings = new MaterialButton(this);
        settings.setText("Настройки помощника");
        settings.setOnClickListener(view -> {
            try {
                startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                Toast.makeText(this, "Выберите Google в настройках приложений по умолчанию.",
                        Toast.LENGTH_LONG).show();
            }
        });
        addSpaced(cardLayout, settings);

        addToggle(content, "Scroll to Translate", PatchSettings.TRANSLATE);
        addSpaced(content, label("Включает штатный перевод с прокруткой в совместимых сборках Google. При запуске Android запрашивает захват всего экрана.", 14, false));
        addToggle(content, "Поиск Google в доке", PatchSettings.GOOGLE_DOCK);
        addSpaced(content, label("Показывает виджет приложения Google в доке. При выключении ярлыки возвращаются на свои места.", 14, false));
        addToggle(content, "Google Swipe Dock-to-Dock", PatchSettings.DOCK_SWIPE);
        addSpaced(content, label("Свайп вверх по поиску открывает ярлыки на 4 секунды. Работает в режиме замены дока.", 14, false));
        addToggle(content, "Google Dock & Stock Apps Dock", PatchSettings.DOCK_STACKED);
        addSpaced(content, label("Показывает поиск над штатным рядом ярлыков и скрывает точки страниц.", 14, false));
        addToggle(content, "Phone Audio Emoji-Patch", PatchSettings.PHONE_AUDIO);
        phoneAudioStatus = label("", 14, false);
        addSpaced(content, phoneAudioStatus);
        addToggle(content, "System Google Sans Font", PatchSettings.GOOGLE_SANS);
        addSpaced(content, label("На поддерживаемой ColorOS меняет системный шрифт через root. В остальных случаях шрифт применяется в выбранных приложениях LSPosed.", 14, false));
        addSpaced(content, label("В LSPosed отметьте «Интерфейс системы», Google и «Рабочий стол». После изменения области действия перезагрузите телефон.", 14, false));
    }

    @Override
    protected void onResume() {
        super.onResume();
        String assistant = Settings.Secure.getString(getContentResolver(), "assistant");
        assistantStatus.setText(LaunchRequest.isGoogle(assistant)
                ? "Выбран помощник Google" : "Выберите Google как помощника");
        try {
            String version = getPackageManager().getPackageInfo(StockPhoneAudio.PHONE, 0).versionName;
            phoneAudioStatus.setText("248.0.1022333004-downloadable".equals(version)
                    || "241.0.991235506-downloadable".equals(version)
                    ? "В установленной сборке «Телефона Google» нет штатных звуковых эмодзи."
                    : "Включает штатные звуковые эмодзи в совместимой сборке. Добавьте «Телефон Google» в область действия LSPosed и перезапустите его после смены настройки.");
        } catch (PackageManager.NameNotFoundException e) {
            phoneAudioStatus.setText("Установите «Телефон Google» со штатными звуковыми эмодзи.");
        }
    }

    private TextView label(String text, int size, boolean bold) {
        var view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        if (bold) view.setTypeface(null, Typeface.BOLD);
        return view;
    }

    private void updateInstalledFont() {
        if (!ColorOsFont.supportedDevice() || !PatchSettings.local(this, PatchSettings.GOOGLE_SANS)) return;
        var upgrades = getSharedPreferences("font_upgrades", MODE_PRIVATE);
        if (upgrades.getBoolean("compact_metrics", false)) return;
        new Thread(() -> {
            synchronized (ColorOsFont.class) {
                if (!upgrades.getBoolean("compact_metrics", false)
                        && PatchSettings.local(this, PatchSettings.GOOGLE_SANS) && ColorOsFont.prepare(this, true)) {
                    upgrades.edit().putBoolean("compact_metrics", true).apply();
                }
            }
        }, "UtkaFontUpgrade").start();
    }

    private void addToggle(LinearLayout layout, String title, String key) {
        var toggle = new MaterialSwitch(this);
        toggle.setText(title);
        toggle.setTextSize(18);
        toggle.setMinHeight(dp(48));
        toggle.setChecked(PatchSettings.local(this, key));
        String otherDockMode = PatchSettings.otherDockMode(key);
        if (otherDockMode != null) dockModeSwitches.put(key, toggle);
        toggle.setOnCheckedChangeListener((button, checked) -> {
            if (checked == PatchSettings.local(this, key)) return;
            if (!PatchSettings.set(this, key, checked)) {
                toggle.setChecked(!checked);
                Toast.makeText(this, "Не удалось сохранить настройку", Toast.LENGTH_SHORT).show();
                return;
            }
            if (checked && otherDockMode != null) {
                MaterialSwitch other = dockModeSwitches.get(otherDockMode);
                if (other != null) other.setChecked(false);
            }
            if (PatchSettings.GOOGLE_SANS.equals(key) && ColorOsFont.supportedDevice()) {
                toggle.setEnabled(false);
                new Thread(() -> {
                    boolean ready = ColorOsFont.prepare(this, checked);
                    runOnUiThread(() -> {
                        toggle.setEnabled(true);
                        if (!ready) {
                            Toast.makeText(this, "Для системной смены шрифта нужен root и свободный профиль шрифта ColorOS",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                    });
                }, "UtkaPrepareFont").start();
            }
        });
        if (!PatchSettings.CTS.equals(key)) {
            addSpaced(layout, toggle);
        } else {
            layout.addView(toggle, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private void addSpaced(LinearLayout layout, android.view.View view) {
        var params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(14);
        layout.addView(view, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

