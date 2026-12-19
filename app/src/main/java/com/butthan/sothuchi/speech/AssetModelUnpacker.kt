package com.butthan.sothuchi.speech

import android.content.Context
import android.content.res.AssetManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object AssetModelUnpacker {

    private const val ASSET_MODEL_DIR = "model-vn"
    private const val SENTINEL_FILE = ".unpacked_vn_v1"

    suspend fun ensureUnpacked(context: Context): File = withContext(Dispatchers.IO) {
        val targetDir = File(context.filesDir, ASSET_MODEL_DIR)
        val sentinel = File(targetDir, SENTINEL_FILE)
        val confCheck = File(targetDir, "conf/mfcc.conf")
        if (sentinel.exists() && confCheck.exists()) {
            return@withContext targetDir
        }

        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        targetDir.mkdirs()

        copyAssetFolder(context.assets, ASSET_MODEL_DIR, targetDir)
        sentinel.writeText("ok")
        targetDir
    }

    private fun copyAssetFolder(assets: AssetManager, assetPath: String, targetDir: File) {
        val children = assets.list(assetPath) ?: return
        if (children.isEmpty()) {
            assets.open(assetPath).use { input ->
                FileOutputStream(targetDir).use { output ->
                    input.copyTo(output)
                }
            }
            return
        }

        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        for (child in children) {
            val childAssetPath = "$assetPath/$child"
            val subChildren = assets.list(childAssetPath)
            val dest = File(targetDir, child)
            if (subChildren != null && subChildren.isNotEmpty()) {
                copyAssetFolder(assets, childAssetPath, dest)
            } else {
                assets.open(childAssetPath).use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }
}
