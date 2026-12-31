package com.neodragon.demo

import android.content.Context
import java.io.File
import java.io.InputStream

/**
 * Where the generator keeps its files. Added for Clipoteca; it is not part of the upstream port.
 *
 * Upstream reads the tokenizer vocabularies and the constant tables from APK assets and takes
 * the Hexagon revision from BuildConfig. Here both come from this object, and the tables are
 * downloaded next to the models, so phones that cannot run the generator pay nothing for it.
 */
object NdFiles {
    /** Hexagon revision the published context binaries were compiled for (Snapdragon 8 Elite, SM8750). */
    const val HTP_ARCH = "v79"

    fun root(ctx: Context): File = File(ctx.filesDir, "generador")
    fun models(ctx: Context): File = File(root(ctx), "modelos")
    fun tables(ctx: Context): File = File(root(ctx), "tablas")

    fun open(ctx: Context, name: String): InputStream = File(tables(ctx), name).inputStream()
}
