package org.iosclone.keyboard.clipboard

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/**
 * Transparent helper activity that requests READ_MEDIA_IMAGES (Android 13+) or
 * READ_EXTERNAL_STORAGE (Android <= 12) on behalf of the InputMethodService so recent
 * screenshots and photos can appear automatically in the clipboard.
 */
class MediaPermissionActivity : ComponentActivity() {

    companion object {
        var onPermissionResult: ((Boolean) -> Unit)? = null
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted: Boolean ->
        if (isGranted) {
            Toast.makeText(this, "Photos access enabled for screenshots & clipboard", Toast.LENGTH_SHORT).show()
            onPermissionResult?.invoke(true)
        } else {
            Toast.makeText(this, "Photos permission is needed to show recent screenshots", Toast.LENGTH_LONG).show()
            onPermissionResult?.invoke(false)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) {
            onPermissionResult?.invoke(true)
            finish()
            return
        }
        requestPermissionLauncher.launch(perm)
    }
}
