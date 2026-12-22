package com.xkisa.genrleditor;

import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PICK_AUDIO = 101;
    private static final int REQ_PICK_CONVERT = 102;
    private static final int REQ_PICK_FOLDER = 103;
    private static final String BASE_PATH = "/sdcard/XkiSaPort/audio";

    private static final Pattern SND_NUM_PATTERN = Pattern.compile("(?:snd|sound[_\\-]?)(\\d+)", Pattern.CASE_INSENSITIVE);

    private final GenrlEditor editor = new GenrlEditor();
    private TextView tvStatus, tvTitle;
    private Button btnBackBanks, btnImportFolder;
    private ListView listView;

    private GenrlEditor.BankEntry currentBank = null;
    private GenrlEditor.SoundEntry pendingReplaceSound = null;

    private static class FolderAudioItem {
        String name;
        Uri uri;
        FolderAudioItem(String name, Uri uri) {
            this.name = name;
            this.uri = uri;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tvStatus);
        tvTitle = findViewById(R.id.tvTitle);
        btnBackBanks = findViewById(R.id.btnBackBanks);
        btnImportFolder = findViewById(R.id.btnImportFolder);
        listView = findViewById(R.id.listView);

        Button btnLoad = findViewById(R.id.btnLoad);
        Button btnSave = findViewById(R.id.btnSave);
        Button btnConvertWav = findViewById(R.id.btnConvertWav);

        requestAllFilesPermission();

        btnLoad.setOnClickListener(v -> loadGenrlFiles());
        btnSave.setOnClickListener(v -> saveGenrlFiles());
        btnBackBanks.setOnClickListener(v -> showBanks());

        btnConvertWav.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/*");
            startActivityForResult(intent, REQ_PICK_CONVERT);
        });

        btnImportFolder.setOnClickListener(v -> {
            if (currentBank == null) return;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            startActivityForResult(intent, REQ_PICK_FOLDER);
        });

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
        btnImportFolder.setVisibility(View.GONE);
        tvTitle.setText("Daftar Bank (" + editor.banks.size() + ")");
        List<String> items = new ArrayList<>();
        for (GenrlEditor.BankEntry b : editor.banks) {
            items.add(String.format(Locale.US, "Bank_%03d  (%d suara)", b.bankIndexInPak + 1, b.sounds.size()));
        }
        listView.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items));
    }

    private void showSounds(GenrlEditor.BankEntry bank) {
        btnBackBanks.setVisibility(View.VISIBLE);
        btnImportFolder.setVisibility(View.VISIBLE);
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
        String[] options = {"Putar (Preview)", "Export ke WAV", "Ganti (MP3 / OGG / M4A / WAV)"};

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
                        intent.setType("audio/*");
                        startActivityForResult(intent, REQ_PICK_AUDIO);
                    }
                }).show();
    }

    private String getDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {}
        return "audio_converted";
    }

    private boolean isSupportedAudioName(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".mp3") || lower.endsWith(".wav") || lower.endsWith(".ogg")
                || lower.endsWith(".m4a") || lower.endsWith(".aac") || lower.endsWith(".flac");
    }

    private List<FolderAudioItem> listAudioFilesInTree(Uri treeUri) {
        List<FolderAudioItem> result = new ArrayList<>();
        String docId = DocumentsContract.getTreeDocumentId(treeUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
        String[] projection = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        try (Cursor c = getContentResolver().query(childrenUri, projection, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String childId = c.getString(0);
                    String name = c.getString(1);
                    String mime = c.getString(2);
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) continue;
                    if (isSupportedAudioName(name) || (mime != null && mime.startsWith("audio/"))) {
                        Uri fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId);
                        result.add(new FolderAudioItem(name, fileUri));
                    }
                }
            }
        }
        Collections.sort(result, Comparator.comparing(a -> a.name.toLowerCase(Locale.US)));
        return result;
    }

    private int extractSoundIndex(String filename) {
        Matcher m = SND_NUM_PATTERN.matcher(filename);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1)) - 1;
            } catch (NumberFormatException ignored) {}
        }
        return -1;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();

        if (requestCode == REQ_PICK_AUDIO && pendingReplaceSound != null) {
            GenrlEditor.SoundEntry target = pendingReplaceSound;
            tvStatus.setText("Status: Mengonversi audio...");
            new Thread(() -> {
                try {
                    GenrlEditor.DecodedAudio audio = GenrlEditor.decodeAnyAudioToMonoPcm16(this, uri);
                    GenrlEditor.applyDecodedAudio(target, audio);
                    runOnUiThread(() -> {
                        tvStatus.setText("Suara diganti (" + audio.sampleRate + " Hz Mono). Tekan SIMPAN!");
                        Toast.makeText(this, "Berhasil diganti! Tekan Simpan untuk menerapkan.", Toast.LENGTH_LONG).show();
                        if (currentBank != null) showSounds(currentBank);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        tvStatus.setText("Gagal konversi: " + e.getMessage());
                        Toast.makeText(this, "Gagal: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            }).start();

        } else if (requestCode == REQ_PICK_CONVERT) {
            String baseName = getDisplayName(uri).replaceAll("\\.[^.]+$", "");
            tvStatus.setText("Status: Mengonversi ke WAV...");
            new Thread(() -> {
                try {
                    GenrlEditor.DecodedAudio audio = GenrlEditor.decodeAnyAudioToMonoPcm16(this, uri);
                    File outDir = new File("/sdcard/Download/GENRL_WAV");
                    if (!outDir.exists()) outDir.mkdirs();
                    File outFile = new File(outDir, baseName + ".wav");
                    GenrlEditor.writeWavFile(audio.pcmMono16, audio.sampleRate, outFile);
                    runOnUiThread(() -> {
                        tvStatus.setText("WAV siap: " + outFile.getAbsolutePath());
                        Toast.makeText(this, "Tersimpan di Download/GENRL_WAV/" + outFile.getName(), Toast.LENGTH_LONG).show();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        tvStatus.setText("Gagal konversi: " + e.getMessage());
                        Toast.makeText(this, "Gagal: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    });
                }
            }).start();

        } else if (requestCode == REQ_PICK_FOLDER && currentBank != null) {
            GenrlEditor.BankEntry bank = currentBank;
            tvStatus.setText("Status: Mengimpor 1 folder ke Bank_" + String.format(Locale.US, "%03d", bank.bankIndexInPak + 1) + "...");
            new Thread(() -> {
                int ok = 0;
                int fail = 0;
                List<FolderAudioItem> files = listAudioFilesInTree(uri);
                for (int i = 0; i < files.size(); i++) {
                    FolderAudioItem item = files.get(i);
                    int idx = extractSoundIndex(item.name);
                    if (idx < 0 || idx >= bank.sounds.size()) {
                        idx = i;
                    }
                    if (idx >= bank.sounds.size()) continue;
                    try {
                        GenrlEditor.DecodedAudio audio = GenrlEditor.decodeAnyAudioToMonoPcm16(this, item.uri);
                        GenrlEditor.applyDecodedAudio(bank.sounds.get(idx), audio);
                        ok++;
                    } catch (Exception e) {
                        fail++;
                    }
                }
                final int totalOk = ok;
                final int totalFail = fail;
                final int totalFiles = files.size();
                runOnUiThread(() -> {
                    tvStatus.setText(String.format(Locale.US,
                            "Import folder selesai: %d/%d berhasil (%d gagal). Tekan SIMPAN!",
                            totalOk, totalFiles, totalFail));
                    Toast.makeText(this, totalOk + " suara berhasil diganti! Tekan Simpan.", Toast.LENGTH_LONG).show();
                    showSounds(bank);
                });
            }).start();
        }
    }
}
