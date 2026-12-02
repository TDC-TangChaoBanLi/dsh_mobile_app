/**
 * 文件作用：接收页面里的 blob/data 下载，分块写入临时文件，再保存到手机“下载”目录。
 */
package com.dshmobile.app.feature.instance

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * App 内的 blob 下载桥。
 *
 * DSH 的“下载”会创建 `blob:` 地址并通过带 `download` 属性的链接点击。Android
 * WebView 的 `DownloadListener` 只处理主框架的 HTTP/HTTPS 下载，收不到这种地址，
 * 因此浏览器能保存、App 内却没有文件。
 *
 * 页面脚本捕获这类点击后，通过 [JavascriptInterface] 把文件内容分块传进来：
 *
 * 1. [begin] 清洗文件名、创建临时文件；
 * 2. [chunk] 按块写入，Base64 解码后的峰值内存只与块大小有关；
 * 3. [end] 把临时文件发布到系统“下载”目录。
 *
 * Android 10 及以上使用 `MediaStore.Downloads`；Android 8 和 9 需要
 * `WRITE_EXTERNAL_STORAGE`，没有权限时退回到应用自己的外部下载目录并提示用户。
 */
class BlobDownloadBridge(context: Context) {
    private val context = context.applicationContext
    private val sessions = ConcurrentHashMap<String, Session>()
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 每次 WebView 创建时生成，页面脚本必须带上它才能开始下载。 */
    private val token: String = UUID.randomUUID().toString()

    /**
     * 把 JavaScript 接口挂到 WebView 上，必须在页面加载前调用。
     *
     * @param view 承载 DSH 页面的 WebView。
     */
    fun attach(view: WebView) {
        view.addJavascriptInterface(this, INTERFACE_NAME)
    }

    /**
     * 在页面里安装捕获 `a[download]` 的脚本；重复调用是安全的。
     *
     * @param view 承载 DSH 页面的 WebView。
     */
    fun install(view: WebView) {
        view.evaluateJavascript(SCRIPT.replace(TOKEN_PLACEHOLDER, token), null)
    }

    /**
     * 开始一次下载。
     *
     * @param name 页面建议的文件名。
     * @param mime 页面给出的 MIME 类型。
     * @param total 页面给出的总字节数，未知时为空字符串或 0。
     * @param token 页面脚本携带的会话令牌。
     * @return 下载标识；令牌错误、文件过大或临时文件无法创建时返回 null。
     */
    @JavascriptInterface
    fun begin(name: String?, mime: String?, total: String?, token: String?): String? {
        if (token != this.token) return null
        if (sessions.size >= MAX_ACTIVE_DOWNLOADS) {
            toast("同时下载的文件太多，请稍后再试", long = true)
            return null
        }
        val expected = total?.toLongOrNull() ?: 0L
        if (expected > MAX_BYTES) {
            toast("文件太大，App 内下载上限为 ${MAX_BYTES / (1024 * 1024)} MB", long = true)
            return null
        }
        val safeName = DownloadNames.sanitize(name)
        val safeMime = mime
            ?.substringBefore(';')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "application/octet-stream"
        val directory = tempDirectory()
        if (directory == null || !directory.isDirectory && !directory.mkdirs()) {
            toast("无法创建下载临时目录", long = true)
            return null
        }
        val file = try {
            File.createTempFile("dsh-download-", ".part", directory)
        } catch (error: IOException) {
            toast("无法创建下载文件：${error.message ?: "未知错误"}", long = true)
            return null
        }
        val output = try {
            FileOutputStream(file)
        } catch (error: IOException) {
            file.delete()
            toast("无法写入下载文件：${error.message ?: "未知错误"}", long = true)
            return null
        }
        val id = UUID.randomUUID().toString()
        sessions[id] = Session(id, file, output, safeName, safeMime)
        toast("开始下载：$safeName")
        return id
    }

    /**
     * 追加一块 Base64 数据。
     *
     * @param id 下载标识。
     * @param base64 页面编码后的字节。
     * @param token 会话令牌。
     * @return 写入成功时为 true；数据为空、超限或写入失败时为 false，并清理该下载。
     */
    @JavascriptInterface
    fun chunk(id: String?, base64: String?, token: String?): Boolean {
        if (token != this.token) return false
        val session = id?.let { sessions[it] } ?: return false
        if (base64 == null) return fail(session, "下载数据为空")
        return try {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            synchronized(session) {
                if (session.closed) return false
                if (session.written + bytes.size > MAX_BYTES) {
                    return failLocked(session, "文件超过 App 内下载上限")
                }
                session.output.write(bytes)
                session.written += bytes.size
            }
            true
        } catch (error: IllegalArgumentException) {
            fail(session, "下载数据格式错误")
        } catch (error: IOException) {
            fail(session, "写入下载文件失败：${error.message ?: "未知错误"}")
        }
    }

    /**
     * 结束下载并发布到“下载”目录。
     *
     * @param id 下载标识。
     * @param token 会话令牌。
     * @return 保存成功时为 true。
     */
    @JavascriptInterface
    fun end(id: String?, token: String?): Boolean {
        if (token != this.token) return false
        val session = id?.let { sessions.remove(it) } ?: return false
        return try {
            synchronized(session) {
                session.closed = true
                session.output.flush()
                session.output.close()
            }
            val saved = publish(session)
            toast(if (saved) "下载完成：${session.name}" else "保存下载文件失败", long = !saved)
            saved
        } catch (error: IOException) {
            toast("保存下载文件失败：${error.message ?: "未知错误"}", long = true)
            false
        } finally {
            session.file.delete()
        }
    }

    /**
     * 取消一次下载并删除临时文件。
     *
     * @param id 下载标识。
     * @param token 会话令牌。
     */
    @JavascriptInterface
    fun abort(id: String?, token: String?) {
        if (token != this.token) return
        val session = id?.let { sessions.remove(it) } ?: return
        discard(session)
    }

    /**
     * 由页面报告的下载错误，只用于提示。
     *
     * @param message 错误信息。
     * @param token 会话令牌。
     */
    @JavascriptInterface
    fun fail(message: String?, token: String?) {
        if (token != this.token) return
        toast(message?.take(200)?.takeIf { it.isNotBlank() } ?: "下载失败", long = true)
    }

    /** 页面销毁或 WebView 重建时中止所有下载，避免临时文件泄漏。 */
    fun closeAll() {
        for (key in sessions.keys.toList()) {
            sessions.remove(key)?.let(::discard)
        }
    }

    /** 临时文件放在应用自己的外部下载目录，避免占用容量较小的缓存分区。 */
    private fun tempDirectory(): File? {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.cacheDir
        return File(base, "dsh-incoming")
    }

    /** 关闭并删除一个未完成的下载。 */
    private fun discard(session: Session) {
        synchronized(session) {
            if (session.closed) return
            session.closed = true
            runCatching { session.output.close() }
        }
        session.file.delete()
    }

    /** 在持有 session 锁时报告失败并清理。 */
    private fun failLocked(session: Session, message: String): Boolean {
        session.closed = true
        runCatching { session.output.close() }
        session.file.delete()
        sessions.remove(session.id)
        toast(message, long = true)
        return false
    }

    /** 在未持有 session 锁时报告失败并清理。 */
    private fun fail(session: Session, message: String): Boolean {
        val result = synchronized(session) { failLocked(session, message) }
        return result
    }

    /**
     * 把临时文件复制到系统下载目录。
     *
     * @return 是否至少写入了一个用户可见的位置。
     */
    private fun publish(session: Session): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishToMediaStore(session)
        } else {
            publishLegacy(session)
        }
    }

    /** Android 10 及以上通过 MediaStore 写入公共下载目录，不需要存储权限。 */
    private fun publishToMediaStore(session: Session): Boolean {
        val resolver = context.contentResolver
        val name = DownloadNames.unique(session.name) { candidate ->
            downloadNameExists(candidate)
        }
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, session.mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (error: Exception) {
            null
        } ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { output ->
                session.file.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IOException("无法打开下载目标文件")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }

    /** Android 8/9 直接写入公共下载目录；没有权限时退回应用外部目录。 */
    private fun publishLegacy(session: Session): Boolean {
        if (hasLegacyWritePermission()) {
            val directory = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (directory != null && (directory.isDirectory || directory.mkdirs())) {
                val name = DownloadNames.unique(session.name) { candidate -> File(directory, candidate).exists() }
                val target = File(directory, name)
                if (copyTo(session.file, target)) {
                    MediaScannerConnection.scanFile(
                        context,
                        arrayOf(target.absolutePath),
                        arrayOf(session.mime),
                        null,
                    )
                    return true
                }
            }
        }
        val fallback = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        if (!fallback.isDirectory && !fallback.mkdirs()) return false
        val name = DownloadNames.unique(session.name) { candidate -> File(fallback, candidate).exists() }
        val target = File(fallback, name)
        if (!copyTo(session.file, target)) return false
        toast("没有存储权限，文件已保存到应用目录：${target.absolutePath}", long = true)
        return true
    }

    /** 复制临时文件到目标；失败时删除半成品。 */
    private fun copyTo(source: File, target: File): Boolean {
        return try {
            source.inputStream().use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            true
        } catch (_: Exception) {
            target.delete()
            false
        }
    }

    /** 判断 Android 8/9 是否已经获得写公共存储的权限。 */
    private fun hasLegacyWritePermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** 查询 MediaStore 中是否已有同名下载文件。 */
    private fun downloadNameExists(name: String): Boolean {
        val projection = arrayOf(MediaStore.Downloads._ID)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ? AND " +
            "${MediaStore.Downloads.RELATIVE_PATH} = ?"
        val args = arrayOf(name, Environment.DIRECTORY_DOWNLOADS + "/")
        return context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            null,
        )?.use { cursor -> cursor.moveToFirst() } ?: false
    }

    /** 在主线程显示短提示。 */
    private fun toast(message: String, long: Boolean = false) {
        mainHandler.post {
            Toast.makeText(context, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    /** 一次进行中的下载。 */
    private class Session(
        val id: String,
        val file: File,
        val output: FileOutputStream,
        val name: String,
        val mime: String,
    ) {
        var written: Long = 0
        var closed: Boolean = false
    }

    companion object {
        /** JavaScript 接口名。 */
        const val INTERFACE_NAME = "DshMobileDownload"

        /** 单文件上限，避免临时文件占满手机。 */
        private const val MAX_BYTES = 1024L * 1024L * 1024L

        /** 同时进行的下载数量上限。 */
        private const val MAX_ACTIVE_DOWNLOADS = 4

        /** 脚本里的令牌占位符。 */
        private const val TOKEN_PLACEHOLDER = "__DSH_DOWNLOAD_TOKEN__"

        /** 页面侧脚本：捕获 blob/data 下载并分块交给 Android。 */
        private const val SCRIPT = """
(function () {
  if (window.__dshMobileBlobDownload) return;
  window.__dshMobileBlobDownload = true;
  var bridge = window.DshMobileDownload;
  if (!bridge) return;
  var TOKEN = '__DSH_DOWNLOAD_TOKEN__';
  var CHUNK = 256 * 1024;

  function isBridgeUrl(url) {
    return /^(blob:|data:)/i.test(url);
  }

  function fallbackName(url) {
    try {
      var parsed = new URL(url);
      var name = decodeURIComponent((parsed.pathname || '').split('/').pop() || '');
      return name || 'download';
    } catch (error) {
      return 'download';
    }
  }

  function bytesToBase64(bytes) {
    var binary = '';
    var step = 0x2000;
    for (var i = 0; i < bytes.length; i += step) {
      binary += String.fromCharCode.apply(null, bytes.subarray(i, i + step));
    }
    return btoa(binary);
  }

  async function save(name, url) {
    var response = await fetch(url, { credentials: 'same-origin' });
    if (!response.ok) throw new Error('HTTP ' + response.status);
    var mime = response.headers.get('content-type') || 'application/octet-stream';
    var total = response.headers.get('content-length') || '';
    var id = bridge.begin(name || fallbackName(url), mime, total, TOKEN);
    if (!id) throw new Error('无法开始下载');
    try {
      if (response.body && response.body.getReader) {
        var reader = response.body.getReader();
        while (true) {
          var step = await reader.read();
          if (step.done) break;
          var bytes = step.value;
          for (var offset = 0; offset < bytes.length; offset += CHUNK) {
            var part = bytes.subarray(offset, Math.min(offset + CHUNK, bytes.length));
            if (!bridge.chunk(id, bytesToBase64(part), TOKEN)) {
              throw new Error('写入下载文件失败');
            }
          }
        }
      } else {
        var buffer = await response.arrayBuffer();
        if (!bridge.chunk(id, bytesToBase64(new Uint8Array(buffer)), TOKEN)) {
          throw new Error('写入下载文件失败');
        }
      }
      if (!bridge.end(id, TOKEN)) throw new Error('保存下载文件失败');
    } catch (error) {
      bridge.abort(id, TOKEN);
      throw error;
    }
  }

  function start(anchor) {
    var name = anchor.download || '';
    var url = anchor.href;
    save(name, url).catch(function (error) {
      bridge.fail('下载失败：' + (error && error.message ? error.message : '未知错误'), TOKEN);
    });
  }

  // 真实点击：捕获阶段先于浏览器的默认下载动作。
  document.addEventListener('click', function (event) {
    var target = event.target;
    if (!target || typeof target.closest !== 'function') return;
    var anchor = target.closest('a[download]');
    if (!anchor || !isBridgeUrl(anchor.href)) return;
    event.preventDefault();
    event.stopImmediatePropagation();
    start(anchor);
  }, true);

  // DSH 用程序化的 anchor.click() 触发下载；部分 WebView 不会把这种点击冒泡到
  // document，所以再包一层 click()，保证离屏创建的下载链接也能被接住。
  if (window.HTMLAnchorElement && HTMLAnchorElement.prototype.click) {
    var nativeClick = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () {
      if (this.download && isBridgeUrl(this.href)) {
        start(this);
        return;
      }
      return nativeClick.call(this);
    };
  }
})()
"""
    }
}
