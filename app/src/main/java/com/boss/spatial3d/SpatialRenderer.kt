package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max

class SpatialRenderer(private val context: Context) : GLSurfaceView.Renderer {

    @Volatile var tiltX = 0f
    @Volatile var tiltY = 0f
    @Volatile var intensity = 0.035f
    @Volatile var zoom = 1.05f
    @Volatile var needsReload = true

    @Volatile var clockEnabled = true
    @Volatile var clockYPos = 0.36f
    @Volatile var clockSizeFactor = 1.0f
    @Volatile var clockColorMode = 0
    @Volatile var targetClockAlpha = 0f
    @Volatile var clockAlpha = 0f
    @Volatile var needsClockRedraw = true

    private var program = 0
    private val textures = IntArray(4)
    private var screenRatio = 0.46f
    private var imageRatio = 0.46f
    private var surfaceW = 1080
    private var surfaceH = 2340
    private var lastMinuteKey = ""

    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer().apply {
            put(floatArrayOf(
                -1f, -1f, 0f, 1f,
                 1f, -1f, 1f, 1f,
                -1f,  1f, 0f, 0f,
                 1f,  1f, 1f, 0f
            ))
            position(0)
        }

    private val vertexShaderCode = """
        attribute vec2 aPos;
        attribute vec2 aTexCoord;
        varying vec2 vTexCoord;
        varying vec2 vScreenUV;
        uniform vec2 uScale;
        void main() {
            gl_Position = vec4(aPos, 0.0, 1.0);
            vTexCoord = (aTexCoord - 0.5) * uScale + 0.5;
            vScreenUV = aTexCoord;
        }
    """.trimIndent()

    private val fragmentShaderCode = """
        precision mediump float;
        uniform sampler2D uBg;
        uniform sampler2D uPhoto;
        uniform sampler2D uMask;
        uniform sampler2D uClock;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uClockAlpha;
        varying vec2 vTexCoord;
        varying vec2 vScreenUV;

        void main() {
            vec2 uv = (vTexCoord - 0.5) / uZoom + 0.5;

            // Balanced horizontal + damped vertical travel keeps grounded cars natural
            vec2 bgUV = clamp(uv + uOffset * vec2(uIntensity * 0.30, uIntensity * 0.18), 0.001, 0.999);
            vec2 clockUV = clamp(vScreenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);
            vec2 fgUV = clamp(uv - uOffset * vec2(uIntensity * 0.62, uIntensity * 0.38), 0.001, 0.999);
            vec2 shadowUV = clamp(fgUV + uOffset * vec2(uIntensity * 0.14, uIntensity * 0.09), 0.001, 0.999);

            vec3 bgColor = texture2D(uBg, bgUV).rgb;
            vec4 clockTex = texture2D(uClock, clockUV);
            vec3 fgColor = texture2D(uPhoto, fgUV).rgb;
            float fgAlpha = smoothstep(0.08, 0.92, texture2D(uMask, fgUV).r);
            float shadowMask = texture2D(uMask, shadowUV).r;

            float cAlpha = clockTex.a * uClockAlpha;
            vec3 midLayer = bgColor * (1.0 - cAlpha) + clockTex.rgb * uClockAlpha;

            // Subtle natural edge depth shadow (no harsh floating dark bar)
            vec3 shadedMid = mix(midLayer, midLayer * 0.88, shadowMask * (1.0 - fgAlpha) * 0.32);
            vec3 finalColor = mix(shadedMid, fgColor, fgAlpha);

            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        program = createProgram(vertexShaderCode, fragmentShaderCode)
        GLES20.glGenTextures(4, textures, 0)
        needsReload = true
        needsClockRedraw = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        surfaceW = max(1, width)
        surfaceH = max(1, height)
        screenRatio = surfaceW.toFloat() / surfaceH.toFloat()
        needsClockRedraw = true
    }

    override fun onDrawFrame(gl: GL10?) {
        if (needsReload) {
            loadTextures()
            needsReload = false
        }

        val currentMin = SimpleDateFormat("HHmm", Locale.getDefault()).format(Date())
        if (needsClockRedraw || currentMin != lastMinuteKey) {
            lastMinuteKey = currentMin
            updateClockTexture(currentMin)
            needsClockRedraw = false
        }

        val diff = targetClockAlpha - clockAlpha
        clockAlpha = if (abs(diff) < 0.01f) targetClockAlpha else clockAlpha + diff * 0.18f

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)

        val scaleX = if (imageRatio > screenRatio) screenRatio / imageRatio else 1f
        val scaleY = if (imageRatio < screenRatio) imageRatio / screenRatio else 1f
        val effectiveZoom = (1.0f + intensity * 1.45f).coerceIn(1.02f, 1.09f)

        val posLoc = GLES20.glGetAttribLocation(program, "aPos")
        val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")

        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)

        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uScale"), scaleX, scaleY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uOffset"), tiltX, tiltY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uIntensity"), intensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uZoom"), effectiveZoom)
        GLES20.glUniform1f(
            GLES20.glGetUniformLocation(program, "uClockAlpha"),
            if (clockEnabled) clockAlpha else 0f
        )

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[0])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uBg"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[1])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uPhoto"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[2])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uMask"), 2)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[3])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uClock"), 3)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun updateClockTexture(timeText: String) {
        val cw = 720
        val ch = (cw / screenRatio).toInt().coerceIn(720, 1680)
        val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.TRANSPARENT)

        if (clockEnabled) {
            val fillColor = when (clockColorMode) {
                1 -> Color.argb(232, 248, 250, 252)
                2 -> Color.argb(225, 225, 35, 65)
                else -> Color.argb(215, 8, 10, 14)
            }

            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = fillColor
                typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                textAlign = Paint.Align.CENTER
                textSize = cw * 0.44f * clockSizeFactor
                letterSpacing = -0.055f
            }

            val cx = cw * 0.5f
            val cy = ch * clockYPos

            canvas.save()
            canvas.scale(0.84f, 1.52f, cx, cy)
            val fm = paint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(timeText, cx, baseline, paint)
            canvas.restore()
        }

        uploadTexture(textures[3], bmp)
        bmp.recycle()
    }

    private fun loadTextures() {
        val photoFile = File(context.filesDir, "photo.png")
        val depthFile = File(context.filesDir, "depth.png")
        val bgFile = File(context.filesDir, "bg.png")
        if (!photoFile.exists() || !depthFile.exists()) return

        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val photoBmp = BitmapFactory.decodeFile(photoFile.absolutePath, opts) ?: return
        val depthBmp = BitmapFactory.decodeFile(depthFile.absolutePath, opts) ?: return
        val bgBmp = if (bgFile.exists()) BitmapFactory.decodeFile(bgFile.absolutePath, opts) else null

        imageRatio = photoBmp.width.toFloat() / photoBmp.height.toFloat()

        uploadTexture(textures[0], bgBmp ?: photoBmp)
        uploadTexture(textures[1], photoBmp)
        uploadTexture(textures[2], depthBmp)

        bgBmp?.recycle()
        photoBmp.recycle()
        depthBmp.recycle()
    }

    private fun uploadTexture(texId: Int, bmp: Bitmap) {
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
    }

    private fun compileShader(type: Int, code: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun createProgram(vCode: String, fCode: String): Int {
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, compileShader(GLES20.GL_VERTEX_SHADER, vCode))
        GLES20.glAttachShader(prog, compileShader(GLES20.GL_FRAGMENT_SHADER, fCode))
        GLES20.glLinkProgram(prog)
        return prog
    }
}
