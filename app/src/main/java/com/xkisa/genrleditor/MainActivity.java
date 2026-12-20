package com.xkisa.genrleditor;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PICK_WAV = 101;
    private static final String BASE_PATH = "/sdcard/XkiSaPort/audio";

    private final GenrlEditor editor = new GenrlEditor();
    private TextView tvStatus, tvTitle;
    private Button btnBackBanks;
    private ListView listView;

    private GenrlEditor.BankEntry currentBank = null;
    private GenrlEditor.SoundEntry pendingReplaceSound = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tvStatus);
        tvTitle = findViewById(R.id.tvTitle);
        btnBackBanks = findViewById(R.id.btnBackBanks);
        listView = findViewById(R.id.listView);

        Button btnLoad = findViewById(R.id.btnLoad);
        Button btnSave = findViewById(R.id.btnSave);

        requestAllFilesPermission();

        btnLoad.setOnClickListener(v -> loadGenrlFiles());
        btnSave.setOnClickListener(v -> saveGenrlFiles());
        btnBackBanks.setOnClickListener(v -> showBanks());

        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (currentBank == null) {
                currentBank = editor.banks.get(position);
                showSounds(currentBank);
            } else {
                GenrlEditor.SoundEntry se = currentBank.sounds.get(position);
                showSoundDialog(se);
            }
        });
    }

    private void requestAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        }
    }

    private void loadGenrlFiles() {
        tvStatus.setText("Status: Membaca GENRL...");
        new Thread(() -> {
            try {
                File pak = new File(BASE_PATH + "/CONFIG/PakFiles.dat");
                File lkup = new File(BASE_PATH + "/CONFIG/BankLkup.dat");
                File genrl = new File(BASE_PATH + "/SFX/GENRL");

                editor.load(pak, lkup, genrl);
                runOnUiThread(() -> {
                    tvStatus.setText("Berhasil memuat " + editor.banks.size() + " bank dari XkiSaPort.");
                    showBanks();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvStatus.setText("Gagal: " + e.getMessage());
                    Toast.makeText(this, "Pastikan izin akses semua file aktif & folder XkiSaPort ada.", Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void saveGenrlFiles() {
        tvStatus.setText("Status: Menyimpan & membuat backup...");
        new Thread(() -> {
            try {
                editor.saveWithBackup();
                runOnUiThread(() -> {
                    tvStatus.setText("Tersimpan! Backup otomatis: GENRL.bak & BankLkup.dat.bak");
                    Toast.makeText(this, "GENRL berhasil disimpan!", Toast.LENGTH_SHORT).show();
                    if (currentBank != null) showSounds(currentBank);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    tvStatus.setText("Gagal simpan: " + e.getMessage());
                    Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void showBanks() {
        currentBank = null;
        btnBackBanks.setVisibility(View.GONE);
        tvTitle.setText("Daftar Bank (" + editor.banks.size() + ")");
        List<String> items = new ArrayList<>();
        for (GenrlEditor.BankEntry b : editor.banks) {
            items.add(String.format(Locale.US, "Bank_%03d  (%d suara)", b.bankIndexInPak + 1, b.sounds.size()));
        }
        listView.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items));
    }

    private void showSounds(GenrlEditor.BankEntry bank) {
        btnBackBanks.setVisibility(View.VISIBLE);
        tvTitle.setText(String.format(Locale.US, "Bank_%03d", bank.bankIndexInPak + 1));
        List<String> items = new ArrayList<>();
        for (GenrlEditor.SoundEntry s : bank.sounds) {
            String tag = s.modified ? " [DIUBAH]" : "";
            items.add(String.format(Locale.US, "sound_%03d | %d Hz | %.2f dtk | %d B%s",
                    s.index + 1, s.sampleRate, s.getDurationSec(), s.pcmData.length, tag));
        }
        listView.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items));
    }

    private void showSoundDialog(GenrlEditor.SoundEntry se) {
        String title = String.format(Locale.US, "Bank_%03d / sound_%03d",
                currentBank.bankIndexInPak + 1, se.index + 1);
        String[] options = {"Putar (Preview)", "Export ke WAV", "Ganti (Import WAV)"};

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        GenrlEditor.playSound(se);
                    } else if (which == 1) {
                        try {
                            File outDir = new File("/sdcard/Download/GENRL_Export");
                            if (!outDir.exists()) outDir.mkdirs();
                            File outFile = new File(outDir, String.format(Locale.US, "bank%03d_snd%03d.wav",
                                    currentBank.bankIndexInPak + 1, se.index + 1));
                            GenrlEditor.exportWav(se, outFile);
                            Toast.makeText(this, "Disimpan ke: " + outFile.getAbsolutePath(), Toast.LENGTH_LONG).show();
                        } catch (Exception e) {
                            Toast.makeText(this, "Gagal export: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    } else if (which == 2) {
                        pendingReplaceSound = se;
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        intent.addCategory(Intent.CATEGORY_OPENABLE);
                        intent.setType("audio/x-wav");
                        startActivityForResult(intent, REQ_PICK_WAV);
                    }
                }).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_WAV && resultCode == RESULT_OK && data != null && pendingReplaceSound != null) {
            try (InputStream is = getContentResolver().openInputStream(data.getData());
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
                GenrlEditor.importWav(pendingReplaceSound, bos.toByteArray());
                Toast.makeText(this, "Suara diganti! Tekan tombol Simpan untuk menerapkan.", Toast.LENGTH_LONG).show();
                showSounds(currentBank);
            } catch (Exception e) {
                Toast.makeText(this, "Gagal import: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }
}
