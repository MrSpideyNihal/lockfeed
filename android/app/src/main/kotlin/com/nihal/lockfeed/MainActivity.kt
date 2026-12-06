package com.nihal.lockfeed

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel

class MainActivity : FlutterActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DailySummary.schedule(applicationContext)
    }

    override fun onResume() {
        super.onResume()
        // Set up and switched on, but not running: something stopped it and nothing could restart it. That may be
        // the phone's battery saver or a force stop by the user; we can't tell which from here. Opening the app
        // fixes it right now; remember it so Home can say so and show how to keep the lock running.
        val store = LockStore.get(this)
        if (UsageLockService.instance == null && UsageLockService.ready(this) && store.enabled &&
            store.lockedApps.isNotEmpty() && store.serviceEverStarted
        ) {
            store.lockWasOffAt = System.currentTimeMillis()
        }
        // Coming back from the permission screens (or any time): start the lock if it can run.
        UsageLockService.ensure(applicationContext)
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val bridge = NativeBridge(applicationContext, isGate = false)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, NativeBridge.CHANNEL)
            .setMethodCallHandler { call, result ->
                if (call.method == "requestNotificationPermission") {
                    // Needs an Activity, so it lives here rather than in NativeBridge.
                    if (Build.VERSION.SDK_INT >= 33 &&
                        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                    ) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
                    }
                    result.success(true)
                } else {
                    bridge.onMethodCall(call, result)
                }
            }
    }
}
