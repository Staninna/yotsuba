package dev.stan.yotsuba.ui.post

import android.annotation.SuppressLint
import android.content.Context
import android.content.MutableContextWrapper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.stan.yotsuba.domain.model.Captcha
import dev.stan.yotsuba.domain.text.Urls
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

enum class CaptchaStep {
    /** Its button was not pressed yet. */
    UNTOUCHED,
    LOADING,

    /** Something wants to be sure there is a person here, and that takes a look at the page. */
    CHECK,

    /** 4chan wants some patience first. */
    WAITING,

    /** The wait is over, or the last one expired. Its button can be pressed. */
    READY,

    /** There is one to solve. */
    OPEN,
    SOLVED,
    ;

    val needsUser: Boolean get() = this == CHECK || this == READY || this == OPEN || this == SOLVED
}

/** [secondsLeft] of [wait] are still to go. The [answer] is there for as long as it counts. */
data class CaptchaState(
    val step: CaptchaStep = CaptchaStep.UNTOUCHED,
    val secondsLeft: Int = 0,
    val wait: Int = 0,
    val answer: Captcha? = null,
)

/**
 * The captchas of the replies being written, for as long as the app runs: the wait that 4chan makes
 * someone sit through goes on, and what was solved still counts, after the reply left the screen. A
 * notification or a link opens an activity of its own, so no activity can keep them.
 */
class Captchas {
    private val _pages = MutableStateFlow<List<CaptchaPage>>(emptyList())
    val pages: StateFlow<List<CaptchaPage>> = _pages

    /** The last one, once it was asked for. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val asked: Flow<CaptchaPage?> = _pages.flatMapLatest { pages ->
        val page = pages.lastOrNull() ?: return@flatMapLatest flowOf(null)
        page.state.map { state -> page.takeIf { state.step != CaptchaStep.UNTOUCHED } }
    }.distinctUntilChanged()

    /** Starts one for a reply, in the place of the one it had. */
    fun open(context: Context, script: String, board: String, threadNo: Long, colors: ColorScheme, dark: Boolean) {
        _pages.value.find { it.isFor(board, threadNo) }?.let(::drop)
        val page = CaptchaPage(context, script, board, threadNo, colors, dark, onGone = ::drop)
        _pages.update { it + page }
    }

    /** It is used up, or no longer wanted. */
    fun drop(page: CaptchaPage) {
        if (page !in _pages.value) return
        _pages.update { it - page }
        page.destroy()
    }

    /** The reply left the screen. A captcha nobody asked for is not worth keeping. */
    fun left(page: CaptchaPage) {
        if (page.state.value.step == CaptchaStep.UNTOUCHED) drop(page)
    }
}

/** The page's own width and height, in its pixels. It is stretched to the width there is. */
internal const val CAPTCHA_WIDTH = 316
internal const val CAPTCHA_HEIGHT = 196

/** In milliseconds. */
private const val CHECK_AFTER = 8000

/**
 * 4chan's own captcha, run by 4chan's own [script] in a page around it. What it shows, how long it
 * makes someone wait and what it remembers is up to that script. Each is good for one post.
 */
@SuppressLint("SetJavaScriptEnabled")
class CaptchaPage(
    context: Context,
    script: String,
    val board: String,
    val threadNo: Long,
    colors: ColorScheme,
    val dark: Boolean,
    onGone: (CaptchaPage) -> Unit,
) {
    private val _state = MutableStateFlow(CaptchaState())
    val state: StateFlow<CaptchaState> = _state

    /** Only borrows the activity while it is on screen, as it outlives that. */
    private val base = MutableContextWrapper(context.applicationContext)

    private val view = WebView(base).apply {
        settings.javaScriptEnabled = true
        // The ticket that says this phone has waited its turn is kept in there.
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // Without this the page's own width counts for nothing and it isn't stretched.
        settings.useWideViewPort = true
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        setBackgroundColor(colors.surfaceContainer.toArgb())
        addJavascriptInterface(Reports(), "yotsuba")
        webViewClient = object : WebViewClient() {
            /** The page itself goes nowhere: a link in it is not what this is for. */
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame

            /** Android takes a page's process when memory is short, and the app with it unless this says otherwise. */
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onGone(this@CaptchaPage)
                return true
            }
        }
        loadDataWithBaseURL(
            if (threadNo > 0) Urls.threadWebUrl(board, threadNo) else "https://boards.4chan.org/$board/",
            captchaPage(script, board, threadNo, dark, colors), "text/html", "utf-8", null,
        )
    }

    fun isFor(board: String, threadNo: Long): Boolean = this.board == board && this.threadNo == threadNo

    /** Shows it in [frame], taken from wherever it was. */
    fun attach(frame: ViewGroup) {
        if (view.parent === frame) return
        (view.parent as? ViewGroup)?.removeView(view)
        base.baseContext = frame.context
        frame.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** A screen on its way out may find that the next one already has it. */
    fun detach(frame: ViewGroup) {
        if (view.parent !== frame) return
        frame.removeView(view)
        base.baseContext = base.applicationContext
    }

    fun destroy() {
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }

    /** What the page calls. It does so on a thread of its own. */
    private inner class Reports {
        @JavascriptInterface
        fun onState(step: String, secondsLeft: Int, challenge: String, response: String) {
            val now = CaptchaStep.entries.find { it.name == step } ?: return
            _state.update { before ->
                CaptchaState(
                    step = now,
                    secondsLeft = secondsLeft,
                    wait = if (before.step == now) maxOf(before.wait, secondsLeft) else secondsLeft,
                    answer = if (now == CaptchaStep.SOLVED) Captcha(challenge, response) else null,
                )
            }
        }
    }
}

private val Color.css: String get() = "#%06x".format(toArgb() and 0xFFFFFF)

/**
 * The smallest page the script works in. It is started the way 4chan's own page does it, with
 * larger buttons as those are made for a mouse, in the app's [colors]. The page looks by itself how
 * far it is, since the script has no way to tell. A challenge without any task counts as solved.
 *
 * Cloudflare can put its "Verify you are human" in the frame that the challenge comes from. Nothing
 * outside that frame can see it, but a challenge alone never takes [CHECK_AFTER] to come.
 */
private fun captchaPage(script: String, board: String, threadNo: Long, dark: Boolean, colors: ColorScheme): String = """
<!doctype html>
<meta name="viewport" content="width=$CAPTCHA_WIDTH,user-scalable=no">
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
var last='',asked=false,since=0;
setInterval(function(){
  var t=TCaptcha,c=t.challengeIdNode?t.challengeIdNode.value:'',r=t.respNode?t.respNode.value:'';
  var done=c&&(t.tasks?t.taskId>=t.tasks.length:(r||c==='noop'));
  var left=t.reloadTs?Math.max(1,Math.ceil((t.reloadTs-Date.now())/1000)):0;
  since=t.frameNode?since||Date.now():0;
  var check=t.ticketCaptchaNode||since&&Date.now()-since>$CHECK_AFTER;
  var step=done?'SOLVED':c?'OPEN':check?'CHECK':since?'LOADING':left?'WAITING':asked?'READY':'UNTOUCHED';
  if(step!=='UNTOUCHED')asked=true;
  if(step!=='WAITING')left=0;
  var now=[step,left,done?c:'',done?r:''].join('\n');
  if(now!==last){last=now;yotsuba.onState(step,left,done?c:'',done?r:'')}
},250);
</script>
""".trimIndent()
