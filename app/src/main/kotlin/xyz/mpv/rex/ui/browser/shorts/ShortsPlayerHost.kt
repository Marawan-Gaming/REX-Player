package xyz.mpv.rex.ui.browser.shorts

import android.util.Xml
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import xyz.mpv.rex.R
import xyz.mpv.rex.ui.player.MPVLifecycleLock
import xyz.mpv.rex.ui.player.MPVView
import xyz.mpv.rex.ui.player.MpvConfigSync
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import org.xmlpull.v1.XmlPullParser

@Composable
fun ShortsPlayerHost(
    modifier: Modifier = Modifier,
    onReady: (MPVView)
