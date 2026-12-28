package dev.stan.yotsuba.ui

import android.util.Base64

/**
 * The address of a script with the parts of 4chan's that the app looks at. It asks for a captcha and
 * solves it by itself: [loadMs] of loading, [waitMs] of waiting, nothing for a while, a challenge in
 * two steps, and after [solvedMs] it expires. No step is shorter than a hidden page's clock can tell.
 */
fun captchaStandIn(waitMs: Int, solvedMs: Int, loadMs: Int = 2000): String {
    val script = """
        var TCaptcha = {
          challengeIdNode: null, respNode: null, frameNode: null, tasks: null, taskId: 0, reloadTs: null,
          setErrorCb: function() {},
          init: function(root, board, thread) {
            var me = this, at = 0;
            function after(ms, then) { at += ms; setTimeout(then, at); }
            me.challengeIdNode = {value: ''}; me.respNode = {value: ''};
            after(1500, function() { me.frameNode = {}; });
            after($loadMs, function() { me.frameNode = null; me.reloadTs = Date.now() + $waitMs; });
            after($waitMs, function() { me.reloadTs = null; });
            after(2000, function() { me.challengeIdNode.value = board + '/' + thread; me.tasks = [1, 2]; me.respNode.value = 'a'; });
            after(2000, function() { me.taskId = 2; me.respNode.value = 'ab'; });
            after($solvedMs, function() { me.challengeIdNode.value = ''; me.respNode.value = ''; me.tasks = null; });
          }
        };
    """.trimIndent()
    return "data:text/javascript;base64," + Base64.encodeToString(script.encodeToByteArray(), Base64.NO_WRAP)
}
