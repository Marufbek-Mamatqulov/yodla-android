package uz.wordbox.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ProgressBar
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import uz.wordbox.app.ui.theme.WordBoxTheme

fun isNetworkConnected(context: Context): Boolean {
    return try {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (e: Exception) {
        Log.e("WordBoxWebView", "Network check error: ${e.message}")
        false
    }
}

/**
 * Injects JavaScript to fix CSS z-index and viewport issues in WebView modals.
 * This ensures modal overlays and content render correctly on Android WebView.
 *
 * The script:
 * 1. Ensures viewport is properly set
 * 2. Fixes z-index stacking contexts for modals/overlays
 * 3. Ensures fixed positioning works correctly
 */
fun injectViewportFix(webView: WebView?) {
    webView?.evaluateJavascript("""
        javascript:(function() {
            try {
                // Ensure viewport meta tag
                var viewport = document.querySelector('meta[name="viewport"]');
                if (!viewport) {
                    var meta = document.createElement('meta');
                    meta.name = 'viewport';
                    meta.content = 'width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=yes';
                    document.head.appendChild(meta);
                }

                // Select overlays/backdrops/modals
                var overlays = document.querySelectorAll('[role="dialog"], [class*="modal"], [class*="overlay"], [class*="popup"], [class*="backdrop"]');

                overlays.forEach(function(el) {
                    // Save original inline styles
                    el.__wb_saved = {
                        display: el.style.display,
                        visibility: el.style.visibility,
                        opacity: el.style.opacity,
                        pointerEvents: el.style.pointerEvents
                    };
                    // Hide overlays until a user gesture targeting a popup trigger occurs
                    el.style.display = 'none';
                    el.style.visibility = 'hidden';
                    el.style.opacity = '0';
                    el.style.pointerEvents = 'none';
                    el.style.transition = 'opacity 150ms ease';
                    el.style.position = 'fixed';
                    el.style.zIndex = '99999';
                });

                function isPopupTrigger(el) {
                    if (!el) return false;
                    if (el.matches && (el.matches('a[target="_blank"], [data-toggle="modal"], [data-open-modal], [class*="open"], [class*="popup"], [class*="modal-trigger"], button, [role="button"]'))) return true;
                    return false;
                }

                function revealOverlays() {
                    overlays.forEach(function(el) {
                        var s = el.__wb_saved || {};
                        el.style.display = s.display || 'block';
                        el.style.visibility = s.visibility || 'visible';
                        el.style.opacity = s.opacity || '1';
                        el.style.pointerEvents = s.pointerEvents || 'auto';
                    });
                    document.removeEventListener('click', gestureHandler, true);
                    document.removeEventListener('touchstart', gestureHandler, true);
                    console.log('[WebView Modal Fix] Overlays revealed after user gesture');
                }

                var gestureHandler = function(e) {
                    var t = e.target;
                    while (t && t !== document) {
                        if (isPopupTrigger(t)) {
                            revealOverlays();
                            return;
                        }
                        t = t.parentElement;
                    }
                };

                // Add capturing listeners so first gesture is detected before site handlers
                document.addEventListener('click', gestureHandler, true);
                document.addEventListener('touchstart', gestureHandler, true);

                console.log('[WebView Modal Fix] Overlays hidden until user gesture');
            } catch (err) {
                console.log('[WebView Modal Fix] error: ' + err);
            }
        })();
    """.trimIndent()) { _ ->
        Log.d("WordBoxWebView", "✅ Viewport fix injected")
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        setContent {
            WordBoxTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    WordBoxWebView("https://www.wordbox.uz/")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WordBoxWebView(url: String) {
    var webView: WebView? by remember { mutableStateOf(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isRefreshing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var currentUrl by remember { mutableStateOf(url) }
    var showDebugOptions by remember { mutableStateOf(false) }
    val pullToRefreshState = rememberPullToRefreshState()
    val context = androidx.compose.ui.platform.LocalContext.current

    // Check network connectivity on first load
    LaunchedEffect(Unit) {
        try {
            Log.d("WordBoxWebView", "🚀 App initialized | Network: ${isNetworkConnected(context)} | URL: $url")
            if (!isNetworkConnected(context)) {
                errorMessage = "No internet connection available. Please check your network and try again."
                isLoading = false
            }
        } catch (e: Exception) {
            Log.e("WordBoxWebView", "Error in LaunchedEffect: ${e.message}", e)
            errorMessage = "App initialization error: ${e.message}"
            isLoading = false
        }
    }

    // Handle back button
    BackHandler(enabled = webView?.canGoBack() == true) {
        webView?.goBack()
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        state = pullToRefreshState,
        onRefresh = {
            if (isNetworkConnected(context)) {
                isRefreshing = true
                errorMessage = null
                Log.d("WordBoxWebView", "🔄 Pull-to-refresh triggered | URL: $currentUrl")
                webView?.reload()
            } else {
                errorMessage = "No internet connection available. Please check your network and try again."
            }
        },
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (errorMessage == null) {
                AndroidView(
                    factory = { context ->
                        try {
                            WebView(context).apply {
                                settings.apply {
                                    // ===== JAVASCRIPT & POPUP SUPPORT =====
                                    javaScriptEnabled = true
                                    javaScriptCanOpenWindowsAutomatically = false
                                    setSupportMultipleWindows(true)

                                    // ===== STORAGE & PERSISTENCE =====
                                    databaseEnabled = true
                                    domStorageEnabled = true
                                    cacheMode = WebSettings.LOAD_DEFAULT

                                    // ===== VIEWPORT & LAYOUT =====
                                    loadWithOverviewMode = true
                                    useWideViewPort = true
                                    setSupportZoom(true)
                                    builtInZoomControls = true
                                    displayZoomControls = false

                                    // ===== MEDIA & CONTENT =====
                                    mediaPlaybackRequiresUserGesture = false
                                    allowFileAccess = true
                                    allowContentAccess = true

                                    // ===== MIXED CONTENT & HTTPS =====
                                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW

                                    // ===== PERFORMANCE & COMPATIBILITY =====
                                    blockNetworkLoads = false
                                    blockNetworkImage = false
                                    userAgentString = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

                                    // ===== MODAL/POPUP SPECIFIC FIXES =====
                                    // Allow viewport meta tag to control scaling (important for modals)
                                    // This prevents modals from rendering off-screen
                                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR1) {
                                        layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                                    }
                                }

                                clearCache(true)

                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        Log.d("WordBoxWebView", "🔄 Page started: $url")
                                        isLoading = true
                                        errorMessage = null
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        Log.d("WordBoxWebView", "✅ Page finished: $url")
                                        isLoading = false
                                        isRefreshing = false
                                        
                                        // Inject viewport fix for proper modal rendering
                                        injectViewportFix(view)
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        val errorCode = error?.errorCode ?: -1
                                        val errorDesc = error?.description ?: "Unknown error"
                                        val requestUrl = request?.url?.toString() ?: "Unknown URL"
                                        val isMainFrame = request?.isForMainFrame == true

                                        Log.e("WordBoxWebView", "❌ Error [Code: $errorCode]: $errorDesc | URL: $requestUrl | MainFrame: $isMainFrame")

                                        if (isMainFrame) {
                                            isLoading = false
                                            isRefreshing = false
                                            errorMessage = "Failed to load: $errorDesc\n\nURL: $requestUrl\nError Code: $errorCode"
                                        }
                                    }

                                    override fun onReceivedSslError(view: WebView?, handler: android.webkit.SslErrorHandler?, error: android.net.http.SslError?) {
                                        Log.e("WordBoxWebView", "🔒 SSL Error: ${error?.primaryError} | URL: ${error?.url}")
                                        Log.e("WordBoxWebView", "SSL Error Details: ${error?.toString()}")

                                        handler?.proceed()
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val requestUrl = request?.url?.toString() ?: return false
                                        Log.d("WordBoxWebView", "📍 URL Loading request: $requestUrl")

                                        return when {
                                            requestUrl.contains("wordbox.uz") || requestUrl.startsWith("file:///android_asset") -> {
                                                Log.d("WordBoxWebView", "  → Loading inside WebView")
                                                false
                                            }
                                            requestUrl.startsWith("tel:") || requestUrl.startsWith("mailto:") || requestUrl.startsWith("tg:") -> {
                                                Log.d("WordBoxWebView", "  → Opening external intent: $requestUrl")
                                                try {
                                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(requestUrl))
                                                    view?.context?.startActivity(intent)
                                                } catch (e: Exception) {
                                                    Log.e("WordBoxWebView", "  → Failed to open intent: ${e.message}")
                                                }
                                                true
                                            }
                                            else -> {
                                                Log.d("WordBoxWebView", "  → Opening external link in browser")
                                                try {
                                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(requestUrl))
                                                    view?.context?.startActivity(intent)
                                                } catch (e: Exception) {
                                                    Log.e("WordBoxWebView", "  → Failed to open browser: ${e.message}")
                                                }
                                                true
                                            }
                                        }
                                    }
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                        Log.d("WordBoxWebView", "📢 JS Alert: $message")
                                        android.app.AlertDialog.Builder(context)
                                            .setMessage(message)
                                            .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                                            .setCancelable(false)
                                            .create()
                                            .show()
                                        return true
                                    }

                                    override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                        Log.d("WordBoxWebView", "❓ JS Confirm: $message")
                                        android.app.AlertDialog.Builder(context)
                                            .setMessage(message)
                                            .setPositiveButton(android.R.string.ok) { _, _ -> result?.confirm() }
                                            .setNegativeButton(android.R.string.cancel) { _, _ -> result?.cancel() }
                                            .setCancelable(false)
                                            .create()
                                            .show()
                                        return true
                                    }

                                    override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult?): Boolean {
                                        Log.d("WordBoxWebView", "📝 JS Prompt: $message")
                                        return super.onJsPrompt(view, url, message, defaultValue, result)
                                    }

                                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                        Log.d("WordBoxWebView", "🌐 Console: ${consoleMessage?.message()} -- From line ${consoleMessage?.lineNumber()} of ${consoleMessage?.sourceId()}")
                                        return true
                                    }

                                    override fun onCreateWindow(
                                        view: WebView?,
                                        isDialog: Boolean,
                                        isUserGesture: Boolean,
                                        resultMsg: android.os.Message?
                                    ): Boolean {
                                        Log.d("WordBoxWebView", "🪟 onCreateWindow called | isDialog: $isDialog | isUserGesture: $isUserGesture")
                                        
                                        // Block popups that are not triggered by a user gesture (prevents auto popups on load)
                                        if (!isUserGesture) {
                                            Log.d("WordBoxWebView", "🪟 Blocked non-user-gesture popup")
                                            return false
                                        }
                                        
                                        // Create a more robust dialog for modal rendering
                                        val dialog = android.app.Dialog(context, android.R.style.Theme_NoTitleBar_Fullscreen).apply {
                                            // Allow dialog to use full screen for proper modal rendering
                                            window?.setLayout(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                            // Avoid dimming or blurring the background behind the dialog
                                            window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                                            window?.setDimAmount(0f)
                                            window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                                        }
                                        
                                        val rootLayout = FrameLayout(context).apply {
                                            layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                        }

                                        val newWebView = WebView(context).apply {
                                            layoutParams = FrameLayout.LayoutParams(
                                                FrameLayout.LayoutParams.MATCH_PARENT,
                                                FrameLayout.LayoutParams.MATCH_PARENT
                                            )
                                            settings.apply {
                                                // Mirror parent WebView settings for modals
                                                javaScriptEnabled = true
                                                domStorageEnabled = true
                                                setSupportMultipleWindows(true)
                                                javaScriptCanOpenWindowsAutomatically = false
                                                loadWithOverviewMode = true
                                                useWideViewPort = true
                                                setSupportZoom(true)
                                                builtInZoomControls = true
                                                displayZoomControls = false
                                                allowFileAccess = true
                                                allowContentAccess = true
                                                databaseEnabled = true
                                                mediaPlaybackRequiresUserGesture = false
                                                userAgentString = view?.settings?.userAgentString ?: "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                                                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                                
                                                // Critical for modal z-index rendering
                                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR1) {
                                                    layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                                                }
                                            }
                                            
                                            // Make modal WebView render transparently and accept focus
                                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                            isFocusable = true
                                            isFocusableInTouchMode = true
                                            requestFocus()
                                            setLayerType(View.LAYER_TYPE_HARDWARE, null)
                                            
                                            webViewClient = object : WebViewClient() {
                                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                                    Log.d("WordBoxWebView", "🪟 Modal loading: $url")
                                                }
                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    Log.d("WordBoxWebView", "🪟 Modal finished: $url")
                                                    // Inject viewport fix for modal positioning
                                                    injectViewportFix(view)
                                                }
                                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                                    Log.e("WordBoxWebView", "🪟 Modal error: ${error?.description}")
                                                }
                                            }
                                        }
                                        
                                        val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
                                            layoutParams = FrameLayout.LayoutParams(
                                                FrameLayout.LayoutParams.MATCH_PARENT,
                                                24
                                            ).apply {
                                                gravity = Gravity.TOP
                                            }
                                            visibility = View.GONE
                                        }

                                        val closeButton = ImageButton(context).apply {
                                            setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
                                            setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                                            layoutParams = FrameLayout.LayoutParams(
                                                120,
                                                120
                                            ).apply {
                                                gravity = Gravity.TOP or Gravity.END
                                                setMargins(0, 40, 40, 0)
                                            }
                                            setOnClickListener { dialog.dismiss() }
                                        }

                                        rootLayout.addView(newWebView)
                                        rootLayout.addView(progressBar)
                                        rootLayout.addView(closeButton)
                                        
                                        dialog.setContentView(rootLayout)
                                        dialog.setCancelable(true)
                                        dialog.show()

                                        newWebView.webChromeClient = object : WebChromeClient() {
                                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                if (newProgress < 100) {
                                                    progressBar.visibility = View.VISIBLE
                                                    progressBar.progress = newProgress
                                                } else {
                                                    progressBar.visibility = View.GONE
                                                }
                                            }
                                            override fun onCloseWindow(window: WebView?) {
                                                Log.d("WordBoxWebView", "🪟 Modal closed")
                                                dialog.dismiss()
                                            }
                                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                                Log.d("WordBoxWebView", "🪟 Modal console: ${consoleMessage?.message()}")
                                                return true
                                            }
                                            override fun onCreateWindow(
                                                view: WebView?,
                                                isDialog: Boolean,
                                                isUserGesture: Boolean,
                                                resultMsg: android.os.Message?
                                            ): Boolean {
                                                if (!isUserGesture) {
                                                    Log.d("WordBoxWebView", "🪟 Nested popup blocked (non-user gesture)")
                                                    return false
                                                }
                                                Log.d("WordBoxWebView", "🪟 Nested modal requested (user gesture)")
                                                // Let the system handle nested popups by returning false
                                                return false
                                            }
                                        }

                                        val transport = resultMsg?.obj as? WebView.WebViewTransport
                                        transport?.webView = newWebView
                                        resultMsg?.sendToTarget()
                                        return true
                                    }
                                }
                                loadUrl(currentUrl)
                                webView = this
                            }
                        } catch (e: Exception) {
                            Log.e("WordBoxWebView", "Error creating WebView: ${e.message}", e)
                            errorMessage = "Failed to initialize WebView: ${e.message}"
                            isLoading = false
                            WebView(context)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    update = {
                        // Update logic if needed
                    }
                )

                if (isLoading && !isRefreshing) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            errorMessage?.let { msg ->
                Card(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Connection Error",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = {
                            if (isNetworkConnected(context)) {
                                errorMessage = null
                                isLoading = true
                                Log.d("WordBoxWebView", "🔄 Retry button pressed | URL: $currentUrl")
                                webView?.reload()
                            } else {
                                // Network still not available, keep showing error
                            }
                        }) {
                            Text("Retry")
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = {
                            showDebugOptions = !showDebugOptions
                        }) {
                            Text("Debug Options")
                        }
                        
                        if (showDebugOptions) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Text(
                                text = "Test URLs:",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(onClick = {
                                currentUrl = "https://www.google.com"
                                errorMessage = null
                                isLoading = true
                                Log.d("WordBoxWebView", "📝 Testing with Google | URL: $currentUrl")
                                webView?.loadUrl(currentUrl)
                            }) {
                                Text("Test: Google.com")
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(onClick = {
                                currentUrl = "https://www.wordbox.uz/"
                                errorMessage = null
                                isLoading = true
                                Log.d("WordBoxWebView", "📝 Testing with WordBox | URL: $currentUrl")
                                webView?.loadUrl(currentUrl)
                            }) {
                                Text("Test: WordBox.uz")
                            }
                        }
                    }
                }
            }
        }
    }
}
