package com.mysunrise.mobile.goals

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.core.content.FileProvider
import java.io.File
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sqrt

internal fun goalShareBitmap(publicProgress: List<Int>): Bitmap {
    require(publicProgress.size in 1..GoalTree.MAX_NODES)
    require(publicProgress.all { it in 0..100 })
    val image = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    canvas.drawColor(0xff0d191e.toInt())
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    paint.color = 0xffadf0d6.toInt()
    paint.textSize = 28f
    canvas.drawText("미루", 540f, 110f, paint)
    paint.color = 0xffeff7f4.toInt()
    paint.textSize = 56f
    canvas.drawText("내가 쌓아온 목표", 540f, 184f, paint)

    val values = publicProgress.sortedDescending()
    val columns = ceil(sqrt(values.size.toDouble())).toInt()
    val rows = (values.size + columns - 1) / columns
    val cell = min(820f / columns, 660f / rows)
    values.chunked(columns).forEachIndexed { row, entries ->
        val y = 580f + (row - (rows - 1) / 2f) * cell
        entries.forEachIndexed { column, progress ->
            val x = 540f + (column - (entries.size - 1) / 2f) * cell
            val radius = min(144f, cell * .38f)
            val shape = Path().apply {
                moveTo(x, y - radius)
                lineTo(x + radius, y + radius * .68f)
                lineTo(x - radius, y + radius * .68f)
                close()
            }
            paint.color = 0xff9fe7c9.toInt()
            paint.alpha = 32 + (progress * 166 / 100)
            canvas.drawPath(shape, paint)
            paint.alpha = 255
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2f
            canvas.drawPath(shape, paint)
            paint.style = Paint.Style.FILL
            paint.color = 0xffffffff.toInt()
            paint.textSize = min(42f, cell * .25f)
            paint.setShadowLayer(3f, 0f, 1f, 0xff0d191e.toInt())
            canvas.drawText("$progress%", x, y + paint.textSize * .52f, paint)
            paint.clearShadowLayer()
        }
    }
    paint.color = 0xffb8ccc8.toInt()
    paint.textSize = 30f
    canvas.drawText("공개한 진행률만 담았어요", 540f, 1000f, paint)
    return image
}

internal fun goalImageIntent(context: Context, image: Bitmap): Intent {
    val folder = File(context.cacheDir, "goal-share")
    check(folder.isDirectory || folder.mkdirs())
    val staleBefore = System.currentTimeMillis() - 72L * 60 * 60 * 1000
    folder.listFiles()?.filter { it.name.startsWith("miru-goals-") && it.extension == "png" &&
        it.lastModified() < staleBefore }?.forEach { it.delete() }
    val output = File.createTempFile("miru-goals-", ".png", folder)
    try {
        output.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.goalshare", output)
        return Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri("미루 목표 카드", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch (error: Exception) {
        output.delete()
        throw error
    }
}
