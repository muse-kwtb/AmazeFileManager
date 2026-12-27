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
 * OpenMT MCP service: local HTTP JSON-RPC server exposing file tools to AI assistants.
 * Part of OpenMT, a fork of Amaze File Manager (GPL-3.0).
 * Original code. Binds 127.0.0.1 only, requires a bearer token, off by default.
 */
package com.amaze.filemanager.openmt;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import android.content.pm.ServiceInfo;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class McpService extends Service {

  public static final int PORT = 8787;
  public static final String PREFS = "openmt_mcp";
  public static final String KEY_TOKEN = "token";
  public static final String KEY_ENABLED = "enabled";
  private static final String CHANNEL_ID = "openmt_mcp";
  private static final int NOTIFICATION_ID = 8787;
  private static final int MAX_READ_BYTES = 512 * 1024;
  private static final int MAX_SEARCH_RESULTS = 200;
  private static final int MAX_BODY_BYTES = 1024 * 1024;
  private static final int MAX_LIST_ENTRIES = 2000;

  private ServerSocket serverSocket;
  private Thread serverThread;
  private volatile boolean running;

  public static String getOrCreateToken(Context context) {
    SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    String token = prefs.getString(KEY_TOKEN, null);
    if (token == null || token.isEmpty()) {
      token = UUID.randomUUID().toString().replace("-", "");
      prefs.edit().putString(KEY_TOKEN, token).apply();
    }
    return token;
  }

  @Override
  public IBinder onBind(Intent intent) {
    return null;
  }

  @Override
  public int onStartCommand(Intent intent, int flags, int startId) {
    int fgType =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
            ? ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            : 0;
    ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), fgType);
    if (!running) {
      running = true;
      serverThread = new Thread(this::serve, "openmt-mcp-server");
      serverThread.start();
    }
    return START_STICKY;
  }

  @Override
  public void onDestroy() {
    running = false;
    if (serverSocket != null) {
      try {
        serverSocket.close();
      } catch (IOException ignored) {
      }
    }
    super.onDestroy();
  }

  private Notification buildNotification() {
    NotificationManager manager =
        (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager != null) {
      manager.createNotificationChannel(
          new NotificationChannel(CHANNEL_ID, "OpenMT MCP", NotificationManager.IMPORTANCE_LOW));
    }
    return new NotificationCompat.Builder(this, CHANNEL_ID)
        .setContentTitle("OpenMT MCP 服务运行中")
        .setContentText("http://127.0.0.1:" + PORT + "/mcp")
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setOngoing(true)
        .build();
  }

  private void serve() {
    try {
      serverSocket = new ServerSocket(PORT, 50, InetAddress.getByName("127.0.0.1"));
      while (running) {
        Socket client = serverSocket.accept();
        new Thread(() -> handle(client), "openmt-mcp-client").start();
      }
    } catch (IOException e) {
      running = false;
      if (serverSocket == null || serverSocket.isClosed()) {
        // Port busy or bind failed: don't linger as a zombie foreground service.
        stopSelf();
      }
    }
  }

  private void handle(Socket client) {
    try (Socket socket = client;
        InputStream in = new BufferedInputStream(socket.getInputStream());
        OutputStream out = socket.getOutputStream()) {
      socket.setSoTimeout(15000);
      String requestLine = readAsciiLine(in);
      if (requestLine == null) return;
      int contentLength = 0;
      String authHeader = "";
      String line;
      while ((line = readAsciiLine(in)) != null && !line.isEmpty()) {
        String lower = line.toLowerCase(Locale.ROOT);
        if (lower.startsWith("content-length:")) {
          try {
            contentLength = Integer.parseInt(line.substring(15).trim());
          } catch (NumberFormatException e) {
            contentLength = -1;
          }
        } else if (lower.startsWith("authorization:")) {
          authHeader = line.substring(14).trim();
        } else if (lower.startsWith("x-mcp-token:")) {
          authHeader = "Bearer " + line.substring(12).trim();
        }
      }
      if (contentLength < 0 || contentLength > MAX_BODY_BYTES) {
        writeResponse(out, 413, errorJson(null, -32600, "request body too large"));
        return;
      }
      byte[] bodyBytes = new byte[contentLength];
      int read = 0;
      while (read < contentLength) {
        int n = in.read(bodyBytes, read, contentLength - read);
        if (n < 0) break;
        read += n;
      }
      String body = new String(bodyBytes, 0, read, StandardCharsets.UTF_8);

      String token = getOrCreateToken(this);
      if (!authHeader.equals("Bearer " + token)) {
        writeResponse(out, 401, errorJson(null, -32001, "unauthorized: bad or missing token"));
        return;
      }
      if (!requestLine.startsWith("POST")) {
        writeResponse(out, 405, errorJson(null, -32600, "only POST /mcp is supported"));
        return;
      }
      writeResponse(out, 200, dispatch(body));
    } catch (Exception ignored) {
      // Client disconnected or malformed request; nothing useful to log here.
    }
  }

  private String readAsciiLine(InputStream in) throws IOException {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    int b;
    boolean any = false;
    while ((b = in.read()) >= 0) {
      any = true;
      if (b == '\n') break;
      if (b != '\r') {
        buffer.write(b);
        if (buffer.size() > 8192) throw new IOException("header line too long");
      }
    }
    if (!any) return null;
    return buffer.toString(StandardCharsets.UTF_8.name());
  }

  private void writeResponse(OutputStream out, int status, String json) throws IOException {
    byte[] payload = json.getBytes(StandardCharsets.UTF_8);
    String head =
        "HTTP/1.1 "
            + status
            + " OK\r\nContent-Type: application/json\r\nContent-Length: "
            + payload.length
            + "\r\nConnection: close\r\n\r\n";
    out.write(head.getBytes(StandardCharsets.UTF_8));
    out.write(payload);
    out.flush();
  }

  private String dispatch(String body) {
    Object id = null;
    try {
      JSONObject request = new JSONObject(body);
      id = request.opt("id");
      String method = request.optString("method", "");
      JSONObject params = request.optJSONObject("params");
      if (params == null) params = new JSONObject();

      switch (method) {
        case "initialize":
          JSONObject init = new JSONObject();
          init.put("protocolVersion", "2024-11-05");
          init.put("serverInfo", new JSONObject().put("name", "openmt").put("version", "0.1.0"));
          init.put("capabilities", new JSONObject().put("tools", new JSONObject()));
          return resultJson(id, init);
        case "ping":
          return resultJson(id, new JSONObject());
        case "tools/list":
          return resultJson(id, new JSONObject().put("tools", toolsList()));
        case "tools/call":
          String name = params.optString("name", "");
          JSONObject args = params.optJSONObject("arguments");
          if (args == null) args = new JSONObject();
          String text = callTool(name, args);
          JSONObject content = new JSONObject().put("type", "text").put("text", text);
          return resultJson(id, new JSONObject().put("content", new JSONArray().put(content)));
        default:
          return errorJson(id, -32601, "method not found: " + method);
      }
    } catch (Exception e) {
      return errorJson(id, -32603, "internal error: " + e.getMessage());
    }
  }

  private JSONArray toolsList() throws JSONException {
    JSONArray tools = new JSONArray();
    tools.put(
        tool(
            "list_files",
            "List files in a directory",
            new JSONObject().put("path", stringProp("Absolute directory path"))));
    tools.put(
        tool(
            "read_text_file",
            "Read a text file (max 512KB)",
            new JSONObject().put("path", stringProp("Absolute file path"))));
    tools.put(
        tool(
            "apk_info",
            "Get package name, version and permissions of an APK file",
            new JSONObject().put("path", stringProp("Absolute APK path"))));
    tools.put(
        tool(
            "search_text",
            "Search file names containing a keyword under a directory (recursive, max 200)",
            new JSONObject()
                .put("path", stringProp("Absolute directory path"))
                .put("keyword", stringProp("File name keyword"))));
    return tools;
  }

  private JSONObject tool(String name, String description, JSONObject properties)
      throws JSONException {
    JSONObject schema =
        new JSONObject().put("type", "object").put("properties", properties);
    return new JSONObject()
        .put("name", name)
        .put("description", description)
        .put("inputSchema", schema);
  }

  private JSONObject stringProp(String description) throws JSONException {
    return new JSONObject().put("type", "string").put("description", description);
  }

  private String callTool(String name, JSONObject args) throws Exception {
    switch (name) {
      case "list_files":
        return listFiles(args.getString("path"));
      case "read_text_file":
        return readTextFile(args.getString("path"));
      case "apk_info":
        return apkInfo(args.getString("path"));
      case "search_text":
        return searchText(args.getString("path"), args.getString("keyword"));
      default:
        throw new IllegalArgumentException("unknown tool: " + name);
    }
  }

  private String listFiles(String path) throws JSONException {
    File dir = new File(path);
    JSONArray result = new JSONArray();
    File[] children = dir.listFiles();
    if (children != null) {
      int count = 0;
      for (File child : children) {
        if (++count > MAX_LIST_ENTRIES) break;
        result.put(
            new JSONObject()
                .put("name", child.getName())
                .put("path", child.getAbsolutePath())
                .put("isDirectory", child.isDirectory())
                .put("size", child.isDirectory() ? 0 : child.length())
                .put("modified", child.lastModified()));
      }
    }
    return new JSONObject().put("path", path).put("entries", result).toString();
  }

  private String readTextFile(String path) throws IOException {
    File file = new File(path);
    if (file.length() > MAX_READ_BYTES) {
      return "error: file too large (" + file.length() + " bytes, limit " + MAX_READ_BYTES + ")";
    }
    try (FileInputStream in = new FileInputStream(file)) {
      byte[] data = new byte[(int) file.length()];
      int offset = 0;
      while (offset < data.length) {
        int n = in.read(data, offset, data.length - offset);
        if (n < 0) break;
        offset += n;
      }
      return new String(data, 0, offset, StandardCharsets.UTF_8);
    }
  }

  private String apkInfo(String path) throws JSONException {
    PackageManager pm = getPackageManager();
    PackageInfo info =
        pm.getPackageArchiveInfo(
            path, PackageManager.GET_PERMISSIONS | PackageManager.GET_ACTIVITIES);
    if (info == null) return "error: cannot parse APK at " + path;
    JSONArray permissions = new JSONArray();
    if (info.requestedPermissions != null) {
      for (String permission : info.requestedPermissions) permissions.put(permission);
    }
    long versionCode =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            ? info.getLongVersionCode()
            : info.versionCode;
    return new JSONObject()
        .put("packageName", info.packageName)
        .put("versionName", info.versionName)
        .put("versionCode", versionCode)
        .put("permissions", permissions)
        .toString();
  }

  private String searchText(String path, String keyword) throws JSONException {
    List<String> hits = new ArrayList<>();
    searchRecursive(new File(path), keyword.toLowerCase(Locale.ROOT), hits, 0);
    JSONArray result = new JSONArray();
    for (String hit : hits) result.put(hit);
    return new JSONObject().put("keyword", keyword).put("matches", result).toString();
  }

  private void searchRecursive(File dir, String keywordLower, List<String> hits, int depth) {
    if (depth > 12 || hits.size() >= MAX_SEARCH_RESULTS) return;
    File[] children = dir.listFiles();
    if (children == null) return;
    for (File child : children) {
      if (hits.size() >= MAX_SEARCH_RESULTS) return;
      if (child.getName().toLowerCase(Locale.ROOT).contains(keywordLower)) {
        hits.add(child.getAbsolutePath());
      }
      if (child.isDirectory()) searchRecursive(child, keywordLower, hits, depth + 1);
    }
  }

  private String resultJson(Object id, JSONObject result) {
    try {
      return new JSONObject()
          .put("jsonrpc", "2.0")
          .put("id", id == null ? JSONObject.NULL : id)
          .put("result", result)
          .toString();
    } catch (JSONException e) {
      return "{\"jsonrpc\":\"2.0\",\"id\":null,\"result\":{}}";
    }
  }

  private String errorJson(Object id, int code, String message) {
    try {
      return new JSONObject()
          .put("jsonrpc", "2.0")
          .put("id", id == null ? JSONObject.NULL : id)
          .put("error", new JSONObject().put("code", code).put("message", message))
          .toString();
    } catch (JSONException e) {
      return "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32603,\"message\":\"error\"}}";
    }
  }
}
