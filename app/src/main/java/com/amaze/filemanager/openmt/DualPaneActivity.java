/*
 * Copyright (C) 2014-2026 Arpit Khurana <arpitkh96@gmail.com>, Vishal Nehra <vishalmeham2@gmail.com>,
 * Emmanuel Messulam<emmanuelbendavid@gmail.com>, Raymond Lai <airwave209gt at gmail.com> and Contributors.
 *
 * This file is part of Amaze File Manager.
 *
 * Amaze File Manager is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */


/*
 * OpenMT dual-pane file browser.
 * Part of OpenMT, a fork of Amaze File Manager (GPL-3.0).
 * This file is original code written for OpenMT.
 */
package com.amaze.filemanager.openmt;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Minimal MT-style dual window: two directory panes side by side.
 * Tap a folder to enter it, long-press a file to copy it to the other pane,
 * long-press a folder header path to go up. Back goes up in the active pane.
 */
public class DualPaneActivity extends AppCompatActivity {

  private final File[] current = new File[2];
  private final List<File>[] entries = new List[2];
  private final ListView[] lists = new ListView[2];
  private final TextView[] headers = new TextView[2];
  private int activePane = 0;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    setTitle("OpenMT 双窗口");

    File start = Environment.getExternalStorageDirectory();
    current[0] = start;
    current[1] = start;

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.HORIZONTAL);

    for (int i = 0; i < 2; i++) {
      final int pane = i;
      LinearLayout column = new LinearLayout(this);
      column.setOrientation(LinearLayout.VERTICAL);
      LinearLayout.LayoutParams columnParams =
          new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
      column.setLayoutParams(columnParams);

      headers[i] = new TextView(this);
      headers[i].setPadding(16, 16, 16, 16);
      headers[i].setTextSize(13);
      headers[i].setOnClickListener(
          v -> {
            activePane = pane;
            goUp(pane);
          });
      column.addView(headers[i]);

      lists[i] = new ListView(this);
      lists[i].setLayoutParams(
          new LinearLayout.LayoutParams(
              LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
      lists[i].setOnItemClickListener(
          (parent, view, position, id) -> {
            activePane = pane;
            if (position >= entries[pane].size()) return;
            File target = entries[pane].get(position);
            if (target.isDirectory()) {
              current[pane] = target;
              refresh(pane);
            } else {
              Toast.makeText(
                      this,
                      target.getName() + "  " + formatSize(target.length()),
                      Toast.LENGTH_SHORT)
                  .show();
            }
          });
      lists[i].setOnItemLongClickListener(
          (parent, view, position, id) -> {
            activePane = pane;
            if (position >= entries[pane].size()) return true;
            File target = entries[pane].get(position);
            showCopyDialog(pane, target);
            return true;
          });
      column.addView(lists[i]);

      if (i == 0) {
        View divider = new View(this);
        divider.setLayoutParams(
            new LinearLayout.LayoutParams(2, LinearLayout.LayoutParams.MATCH_PARENT));
        divider.setBackgroundColor(0xFF888888);
        root.addView(column);
        root.addView(divider);
      } else {
        root.addView(column);
      }
    }

    setContentView(root);
    refresh(0);
    refresh(1);
    Toast.makeText(this, "点目录进入，点顶部路径返回上级，长按复制到另一窗口", Toast.LENGTH_LONG).show();
  }

  private void refresh(int pane) {
    headers[pane].setText((pane == 0 ? "左: " : "右: ") + current[pane].getAbsolutePath());
    File[] children = current[pane].listFiles();
    List<File> dirs = new ArrayList<>();
    List<File> files = new ArrayList<>();
    if (children != null) {
      for (File child : children) {
        if (child.isDirectory()) dirs.add(child);
        else files.add(child);
      }
    }
    Collections.sort(dirs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
    Collections.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
    entries[pane] = new ArrayList<>();
    entries[pane].addAll(dirs);
    entries[pane].addAll(files);

    List<String> labels = new ArrayList<>();
    for (File entry : entries[pane]) {
      labels.add(entry.isDirectory() ? "[目录] " + entry.getName() : entry.getName());
    }
    if (labels.isEmpty()) labels.add("(空目录 / 无权限)");
    lists[pane].setAdapter(
        new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels));
  }

  private void goUp(int pane) {
    File parent = current[pane].getParentFile();
    if (parent != null) {
      current[pane] = parent;
      refresh(pane);
    }
  }

  private void showCopyDialog(int pane, File target) {
    int other = 1 - pane;
    new AlertDialog.Builder(this)
        .setTitle(target.getName())
        .setMessage("复制到另一窗口？\n目标: " + current[other].getAbsolutePath())
        .setPositiveButton(
            "复制",
            (dialog, which) ->
                new Thread(
                        () -> {
                          String result;
                          try {
                            copyRecursively(target, new File(current[other], target.getName()));
                            result = "复制完成: " + target.getName();
                          } catch (IOException e) {
                            result = "复制失败: " + e.getMessage();
                          }
                          final String message = result;
                          runOnUiThread(
                              () -> {
                                if (isFinishing() || isDestroyed()) return;
                                Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
                                refresh(other);
                              });
                        })
                    .start())
        .setNegativeButton("取消", null)
        .show();
  }

  private void copyRecursively(File source, File dest) throws IOException {
    String srcPath = source.getCanonicalPath();
    String destPath = dest.getCanonicalPath();
    if (srcPath.equals(destPath)) {
      throw new IOException("目标与源相同，已取消复制");
    }
    if (source.isDirectory() && destPath.startsWith(srcPath + File.separator)) {
      throw new IOException("不能把目录复制到它自己的子目录里");
    }
    if (source.isDirectory()) {
      if (!dest.exists() && !dest.mkdirs()) {
        throw new IOException("无法创建目录 " + dest.getAbsolutePath());
      }
      File[] children = source.listFiles();
      if (children != null) {
        for (File child : children) {
          copyRecursively(child, new File(dest, child.getName()));
        }
      }
    } else {
      try (InputStream in = new FileInputStream(source);
          OutputStream out = new FileOutputStream(dest)) {
        byte[] buffer = new byte[64 * 1024];
        int read;
        while ((read = in.read(buffer)) > 0) {
          out.write(buffer, 0, read);
        }
      }
    }
  }

  private String formatSize(long bytes) {
    if (bytes < 1024) return bytes + " B";
    if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
    return String.format("%.1f MB", bytes / 1024.0 / 1024.0);
  }

  @Override
  public void onBackPressed() {
    File parent = current[activePane].getParentFile();
    if (parent != null
        && !current[activePane]
            .getAbsolutePath()
            .equals(Environment.getExternalStorageDirectory().getAbsolutePath())) {
      current[activePane] = parent;
      refresh(activePane);
    } else {
      super.onBackPressed();
    }
  }

  // Keep Arrays import referenced for future sort options.
  @SuppressWarnings("unused")
  private static final List<String> SORT_OPTIONS = Arrays.asList("name", "size", "date");
}
