package dev.stan.yotsuba.ui.post

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import dev.stan.yotsuba.domain.model.Captcha
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.ui.theme.LocalDarkTheme

/** The page's own width and height, in its pixels. It is stretched to the width there is. */
private const val WIDTH = 316
private const val HEIGHT = 196

/**
 * 4chan's own captcha, run by 4chan's own [script] in a page around it. What it shows, how long it
 * makes someone wait and what it remembers is up to that script. A new [round] starts over.
 * [onChange] gets the answer once it is complete, and null when it no longer counts.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CaptchaView(script: String, board: String, threadNo: Long, round: Int, onChange: (Captcha?) -> Unit) {
    val report by rememberUpdatedState(onChange)
    val colors = MaterialTheme.colorScheme
    val dark = LocalDarkTheme.current
    key(round, script, dark) {
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    // The ticket that says this phone has waited its turn is kept in there.
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    // Without this the page's own width counts for nothing and it isn't stretched.
                    settings.useWideViewPort = true
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    setBackgroundColor(colors.surfaceContainer.toArgb())
                    addJavascriptInterface(Answers(this) { report(it) }, "yotsuba")
                    webViewClient = object : WebViewClient() {
                        /** The page itself goes nowhere: a link in it is not what this is for. */
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
                    }
                    loadDataWithBaseURL(
                        if (threadNo > 0) Urls.threadWebUrl(board, threadNo) else "https://boards.4chan.org/$board/",
                        captchaPage(script, board, threadNo, dark, colors), "text/html", "utf-8", null,
                    )
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier.fillMaxWidth().aspectRatio(WIDTH.toFloat() / HEIGHT),
        )
    }
}

private val Color.css: String get() = "#%06x".format(toArgb() and 0xFFFFFF)

/** What the page calls. It does so on a thread of its own. */
private class Answers(private val view: WebView, private val report: (Captcha?) -> Unit) {
    @JavascriptInterface
    fun onAnswer(challenge: String, response: String) {
        view.post { report(if (challenge.isEmpty()) null else Captcha(challenge, response)) }
    }
}

/**
 * The smallest page the script works in. It is started the way 4chan's own page does it, with
 * larger buttons as those are made for a mouse, in the app's [colors]. The page looks for the answer
 * by itself, since the script has no way to tell that it is done. A challenge without any task
 * counts as solved.
 */
private fun captchaPage(script: String, board: String, threadNo: Long, dark: Boolean, colors: ColorScheme): String = """
<!doctype html>
<meta name="viewport" content="width=$WIDTH,user-scalable=no">
<style>
body{margin:0;padding:8px;font:13px sans-serif;color:${colors.onSurface.css}}
#t-root{height:auto!important;min-height:166px;box-shadow:none!important;background:transparent!important;color:inherit!important}
#t-load,#t-next{height:36px!important;padding:0 16px!important;border:0;border-radius:18px;font:500 14px sans-serif!important;background:${colors.secondaryContainer.css};color:${colors.onSecondaryContainer.css}!important}
#t-load:disabled,#t-next:disabled{opacity:.4}
#t-slider{height:32px;accent-color:${colors.primary.css}}
#error:not(:empty){padding:6px 0}
</style>
<div id="t-root"></div><div id="error"></div>
<script src="$script"></script>
<script>
TCaptcha.init(document.getElementById('t-root'),'$board',$threadNo,0,$dark);
TCaptcha.setErrorCb(function(text){document.getElementById('error').innerHTML=text||''});
var last='';
setInterval(function(){
  var t=TCaptcha,c=t.challengeIdNode?t.challengeIdNode.value:'',r=t.respNode?t.respNode.value:'';
  var done=c&&(t.tasks?t.taskId>=t.tasks.length:(r||c==='noop'));
  var now=done?c+'\n'+r:'';
  if(now!==last){last=now;yotsuba.onAnswer(done?c:'',done?r:'')}
},250);
</script>
""".trimIndent()
