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
 * OpenMT MCP settings screen: toggle, address and token display.
 * Part of OpenMT, a fork of Amaze File Manager (GPL-3.0). Original code.
 */
package com.amaze.filemanager.openmt;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;

public class McpActivity extends AppCompatActivity {

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    setTitle("OpenMT MCP 服务");

    SharedPreferences prefs = getSharedPreferences(McpService.PREFS, Context.MODE_PRIVATE);
    String token = McpService.getOrCreateToken(this);

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(48, 48, 48, 48);

    TextView info = new TextView(this);
    info.setText(
        "本地 MCP 服务，供 AI 助手调用文件工具。\n"
            + "地址: http://127.0.0.1:"
            + McpService.PORT
            + "/mcp\n"
            + "令牌: "
            + token
            + "\n\n请求头: Authorization: Bearer <令牌>\n"
            + "工具: list_files / read_text_file / apk_info / search_text\n"
            + "仅监听本机，默认关闭。");
    info.setTextSize(15);
    root.addView(info);

    Switch toggle = new Switch(this);
    toggle.setText("启用 MCP 服务");
    toggle.setChecked(prefs.getBoolean(McpService.KEY_ENABLED, false));
    toggle.setOnCheckedChangeListener(
        (buttonView, isChecked) -> {
          prefs.edit().putBoolean(McpService.KEY_ENABLED, isChecked).apply();
          Intent intent = new Intent(this, McpService.class);
          if (isChecked) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
              startForegroundService(intent);
            } else {
              startService(intent);
            }
            Toast.makeText(this, "MCP 服务已启动", Toast.LENGTH_SHORT).show();
          } else {
            stopService(intent);
            Toast.makeText(this, "MCP 服务已停止", Toast.LENGTH_SHORT).show();
          }
        });
    root.addView(toggle);

    Button copy = new Button(this);
    copy.setText("复制地址和令牌");
    copy.setOnClickListener(
        v -> {
          ClipboardManager clipboard =
              (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
          if (clipboard != null) {
            clipboard.setPrimaryClip(
                ClipData.newPlainText(
                    "openmt-mcp", "http://127.0.0.1:" + McpService.PORT + "/mcp\n" + token));
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show();
          }
        });
    root.addView(copy);

    setContentView(root);
  }
}
