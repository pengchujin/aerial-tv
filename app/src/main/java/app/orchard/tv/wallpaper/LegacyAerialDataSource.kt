package app.orchard.tv.wallpaper

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpUtil
import app.orchard.tv.R
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.TreeMap
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory

/** Android 5 and 6 ignore the network security config. Trust Apple's root only for its film host. */
@OptIn(UnstableApi::class)
internal class LegacyAerialDataSource(private val connect: (URL) -> HttpsURLConnection) : BaseDataSource(true) {
    private var connection: HttpsURLConnection? = null
    private var input: InputStream? = null
    private var opened = false
    private var remaining = C.LENGTH_UNSET.toLong()

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val url = URL(dataSpec.uri.toString())
        if (url.protocol != "https" || url.host != "sylvan.apple.com" || url.userInfo != null ||
            (url.port != -1 && url.port != 443)
        ) throw IOException("Not an Apple aerial video URL")

        val request = connect(url)
        connection = request
        try {
            request.instanceFollowRedirects = false
            request.useCaches = false
            request.connectTimeout = 5_000
            request.readTimeout = 8_000
            request.setRequestProperty("Accept-Encoding", "identity")
            HttpUtil.buildRangeRequestHeader(dataSpec.position, dataSpec.length)?.let {
                request.setRequestProperty("Range", it)
            }
            val status = request.responseCode
            val range = request.getHeaderField("Content-Range")
            val documentSize = HttpUtil.getDocumentSize(range)
            val atEnd = status == 416 && dataSpec.position == documentSize
            if (atEnd) {
                remaining = 0
            } else {
                if (status == 416) throw DataSourceException(ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
                val validPartial = status == HttpURLConnection.HTTP_PARTIAL &&
                    range?.substringBefore('-') == "bytes ${dataSpec.position}"
                if (!validPartial && (status != HttpURLConnection.HTTP_OK || dataSpec.position != 0L)) {
                    throw IOException("Unexpected response to Apple aerial request: HTTP $status ($range)")
                }
                // A 206 may cover only part of the requested span. CacheDataSource treats the
                // length of an open-ended read (and an early end of input) as the film's end.
                // Count to the known end so read() reports an incomplete transfer on a short body.
                val length = if (validPartial && documentSize != C.LENGTH_UNSET.toLong()) {
                    if (documentSize <= dataSpec.position) throw IOException("Invalid Apple aerial range: $range")
                    documentSize - dataSpec.position
                } else {
                    HttpUtil.getContentLength(request.getHeaderField("Content-Length"), range)
                }
                remaining = when {
                    dataSpec.length == C.LENGTH_UNSET.toLong() -> length
                    length == C.LENGTH_UNSET.toLong() -> dataSpec.length
                    else -> minOf(dataSpec.length, length)
                }
                input = request.inputStream
            }
            opened = true
            transferStarted(dataSpec)
            return remaining
        } catch (failure: Exception) {
            runCatching { close() }
            throw failure
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val allowed = if (remaining == C.LENGTH_UNSET.toLong()) length else minOf(remaining, length.toLong()).toInt()
        val count = checkNotNull(input).read(buffer, offset, allowed)
        if (count < 0) {
            if (remaining != C.LENGTH_UNSET.toLong()) throw EOFException("Incomplete Apple aerial response")
            return C.RESULT_END_OF_INPUT
        }
        if (remaining != C.LENGTH_UNSET.toLong()) remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = connection?.let { Uri.parse(it.url.toString()) }

    override fun getResponseHeaders(): Map<String, List<String>> =
        TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER).apply {
            connection?.headerFields?.forEach { (name, values) -> if (name != null) put(name, values) }
        }

    override fun close() {
        try {
            input?.close()
        } finally {
            input = null
            connection?.disconnect()
            connection = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    companion object {
        private var sockets: SSLSocketFactory? = null

        @Synchronized
        private fun sockets(context: Context): SSLSocketFactory = sockets ?: run {
            val certificate = context.resources.openRawResource(R.raw.apple_root_ca).use {
                CertificateFactory.getInstance("X.509").generateCertificate(it)
            }
            val roots = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("apple", certificate)
            }
            val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(roots) }
            SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }.socketFactory.also { sockets = it }
        }

        fun factory(context: Context): DataSource.Factory = DataSource.Factory {
            LegacyAerialDataSource { url ->
                // Set this connection's factory only; leave hostname verification intact.
                val socketFactory = sockets(context)
                (url.openConnection() as HttpsURLConnection).apply { sslSocketFactory = socketFactory }
            }
        }
    }
}
