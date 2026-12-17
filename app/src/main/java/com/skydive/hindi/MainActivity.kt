package com.skydive.hindi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

object SecureKeys {
    fun getPrefs(ctx: Context) = EncryptedSharedPreferences.create(
        ctx,
        "skydive_keys",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )
}

class MainActivity : ComponentActivity() {
    private val permsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = SecureKeys.getPrefs(this)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    var soniox by remember { mutableStateOf(prefs.getString("soniox_key", "") ?: "") }
                    var openRouter by remember { mutableStateOf(prefs.getString("openrouter_key", "") ?: "") }

                    Column(
                        Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("Skydive Hindi", style = MaterialTheme.typography.headlineSmall)

                        OutlinedTextField(
                            value = soniox,
                            onValueChange = { soniox = it },
                            label = { Text("Soniox API Key") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = openRouter,
                            onValueChange = { openRouter = it },
                            label = { Text("OpenRouter API Key") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Button(onClick = {
                            prefs.edit()
                                .putString("soniox_key", soniox.trim())
                                .putString("openrouter_key", openRouter.trim())
                                .apply()
                            val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                perms.add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            permsLauncher.launch(perms.toTypedArray())
                        }) { Text("1. Save Keys & Allow Mic") }

                        Button(onClick = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        }) { Text("2. Enable Accessibility Service") }

                        Button(onClick = {
                            if (!Settings.canDrawOverlays(this@MainActivity)) {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            }
                        }) { Text("3. Enable Overlay Permission") }

                        Button(onClick = {
                            startForegroundService(Intent(this@MainActivity, FloatingIslandService::class.java))
                        }) { Text("4. Start Skydive Pill") }
                    }
                }
            }
        }
    }
}
