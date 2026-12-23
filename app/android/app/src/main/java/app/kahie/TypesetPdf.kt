package app.kahie

import android.content.Context
import com.sun.jna.Library
import com.sun.jna.Native
import dalvik.system.BaseDexClassLoader
import java.io.File
import java.util.zip.ZipInputStream

/**
 * The PDF made by Typst, from the Markdown export of a notebook: headings, justified text over
 * pages, lists, pictures and properly set formulas. The library (`typeset/` at the root of the
 * repository) is in the optional module "Typeset PDF" ([Modules.TYPESET]).
 */
object TypesetPdf {
    private interface Lib : Library {
        fun kahie_typeset_pdf(dir: String, out: String, err: ByteArray, errLen: Long): Int
    }

    /** True when the module is installed. */
    fun available(ctx: Context) = Modules.isInstalled(ctx, Modules.TYPESET)

    /** Unpacks a Markdown export (`notebook.md` + `assets/`, as a ZIP) into `dir`; entries that would leave it are skipped. */
    fun unzip(zip: File, dir: File) {
        dir.mkdirs()
        val root = dir.canonicalPath + File.separator
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(dir, e.name)
                if (e.isDirectory || !f.canonicalPath.startsWith(root)) continue
                f.parentFile?.mkdirs()
                f.outputStream().use { z.copyTo(it) }
            }
        }
    }

    /** Typesets `dir/notebook.md` into `out`; null when done, else what went wrong. Slow: not on the main thread. */
    fun make(ctx: Context, dir: File, out: File): String? {
        val path = (ctx.classLoader as? BaseDexClassLoader)?.findLibrary("kahie_typeset") ?: return "module not installed"
        return runCatching {
            val lib = Native.load(path, Lib::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
            val err = ByteArray(512)
            if (lib.kahie_typeset_pdf(dir.path, out.path, err, err.size.toLong()) == 0) null
            else String(err, Charsets.UTF_8).substringBefore('\u0000').ifBlank { "failed" }
        }.getOrElse { it.message ?: it.javaClass.simpleName }
    }
}
