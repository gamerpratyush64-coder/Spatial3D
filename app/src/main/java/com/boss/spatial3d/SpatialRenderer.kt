package com.boss.spatial3d

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.view.Surface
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
    @Volatile var useVideoBg = false
    @Volatile var useSeparateHome = false
    @Volatile var isLockscreen = true

    @Volatile var clockConfig = ClockConfig()
    @Volatile var targetClockAlpha = 0f
    @Volatile var clockAlpha = 0f
    @Volatile var needsClockRedraw = true

    private var photoProgram = 0
    private var videoProgram = 0
    private val textures = IntArray(4)       // 0=lockBg, 1=lockPhoto, 2=lockMask, 3=clock
    private val homeTextures = IntArray(3)   // 0=homeBg, 1=homePhoto, 2=homeMask
    private var hasHomeTextures = false

    private var videoTexId = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null
    private var mediaPlayer: MediaPlayer? = null
    @Volatile private var videoFrameAvailable = false

    private var screenRatio = 0.46f
    private var lockRatio = 0.46f
    private var homeRatio = 0.46f
    private var videoRatio = 0.46f
    private var lastTimeKey = ""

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

    private val photoFragmentShader = """
        precision mediump float;
        uniform sampler2D uBg;
        uniform sampler2D uPhoto;
        uniform sampler2D uMask;
        uniform sampler2D uClock;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uClockAlpha;
        uniform float uClockBehind;
        varying vec2 vTexCoord;
        varying vec2 vScreenUV;

        void main() {
            vec2 uv = (vTexCoord - 0.5) / uZoom + 0.5;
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
            vec3 finalColor;
            if (uClockBehind > 0.5) {
                vec3 midLayer = bgColor * (1.0 - cAlpha) + clockTex.rgb * uClockAlpha;
                vec3 shadedMid = mix(midLayer, midLayer * 0.88, shadowMask * (1.0 - fgAlpha) * 0.32);
                finalColor = mix(shadedMid, fgColor, fgAlpha);
            } else {
                vec3 shadedBg = mix(bgColor, bgColor * 0.88, shadowMask * (1.0 - fgAlpha) * 0.32);
                vec3 scene = mix(shadedBg, fgColor, fgAlpha);
                finalColor = scene * (1.0 - cAlpha) + clockTex.rgb * uClockAlpha;
            }
            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    private val videoFragmentShader = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uVideoBg;
        uniform sampler2D uClock;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uClockAlpha;
        varying vec2 vTexCoord;
        varying vec2 vScreenUV;

        void main() {
            vec2 uv = (vTexCoord - 0.5) / uZoom + 0.5;
            vec2 vidUV = clamp(uv + uOffset * vec2(uIntensity * 0.35, uIntensity * 0.22), 0.001, 0.999);
            vec2 clockUV = clamp(vScreenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);

            vec3 bgColor = texture2D(uVideoBg, vidUV).rgb;
            vec4 clockTex = texture2D(uClock, clockUV);
            float cAlpha = clockTex.a * uClockAlpha;
            vec3 finalColor = bgColor * (1.0 - cAlpha) + clockTex.rgb * uClockAlpha;
            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        photoProgram = createProgram(vertexShaderCode, photoFragmentShader)
        videoProgram = createProgram(vertexShaderCode, videoFragmentShader)
        GLES20.glGenTextures(4, textures, 0)
        GLES20.glGenTextures(3, homeTextures, 0)

        val vTex = IntArray(1)
        GLES20.glGenTextures(1, vTex, 0)
        videoTexId = vTex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        videoSurfaceTexture = SurfaceTexture(videoTexId).apply { setOnFrameAvailableListener { videoFrameAvailable = true } }
        videoSurface = Surface(videoSurfaceTexture)
        needsReload = true
        needsClockRedraw = true
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        screenRatio = max(1, width).toFloat() / max(1, height).toFloat()
        needsClockRedraw = true
    }

    fun pauseVideo() { try { if (mediaPlayer?.isPlaying == true) mediaPlayer?.pause() } catch (_: Exception) {} }
    fun resumeVideo() { if (useVideoBg) try { mediaPlayer?.start() } catch (_: Exception) {} }
    fun releaseVideo() { try { mediaPlayer?.stop(); mediaPlayer?.release() } catch (_: Exception) {}; mediaPlayer = null }

    override fun onDrawFrame(gl: GL10?) {
        if (needsReload) {
            if (useVideoBg) setupVideoPlayer() else { releaseVideo(); loadTextures() }
            needsReload = false
        }

        val fmt = if (ClockStyleRenderer.needsSecondTicks(clockConfig.style)) "HHmmss" else "HHmm"
        val currentKey = SimpleDateFormat(fmt, Locale.getDefault()).format(Date())
        if (needsClockRedraw || currentKey != lastTimeKey) {
            lastTimeKey = currentKey
            updateClockTexture()
            needsClockRedraw = false
        }

        val diff = targetClockAlpha - clockAlpha
        clockAlpha = if (abs(diff) < 0.01f) targetClockAlpha else clockAlpha + diff * 0.18f

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val effectiveZoom = (1.0f + intensity * 1.45f).coerceIn(1.02f, 1.09f)
        val hasClockOrText = clockConfig.enabled || clockConfig.customText.isNotBlank()

        if (useVideoBg && mediaPlayer != null) {
            if (videoFrameAvailable) {
                try { videoSurfaceTexture?.updateTexImage() } catch (_: Exception) {}
                videoFrameAvailable = false
            }
            GLES20.glUseProgram(videoProgram)
            val scaleX = if (videoRatio > screenRatio) screenRatio / videoRatio else 1f
            val scaleY = if (videoRatio < screenRatio) videoRatio / screenRatio else 1f
            bindQuad(videoProgram)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uScale"), scaleX, scaleY)
            GLES20.glUniform2f(GLES20.glGetUniformLocation(videoProgram, "uOffset"), tiltX, tiltY)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uIntensity"), intensity)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uZoom"), effectiveZoom)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(videoProgram, "uClockAlpha"), if (hasClockOrText) clockAlpha else 0f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexId)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uVideoBg"), 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[3])
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uClock"), 1)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            return
        }

        val showHome = !isLockscreen && useSeparateHome && hasHomeTextures
        val activeRatio = if (showHome) homeRatio else lockRatio
        val bgTex = if (showHome) homeTextures[0] else textures[0]
        val photoTex = if (showHome) homeTextures[1] else textures[1]
        val maskTex = if (showHome) homeTextures[2] else textures[2]

        GLES20.glUseProgram(photoProgram)
        val scaleX = if (activeRatio > screenRatio) screenRatio / activeRatio else 1f
        val scaleY = if (activeRatio < screenRatio) activeRatio / screenRatio else 1f
        bindQuad(photoProgram)

        GLES20.glUniform2f(GLES20.glGetUniformLocation(photoProgram, "uScale"), scaleX, scaleY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(photoProgram, "uOffset"), tiltX, tiltY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(photoProgram, "uIntensity"), intensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(photoProgram, "uZoom"), effectiveZoom)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(photoProgram, "uClockAlpha"), if (hasClockOrText) clockAlpha else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(photoProgram, "uClockBehind"), if (clockConfig.behindSubject) 1f else 0f)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(photoProgram, "uBg"), 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, photoTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(photoProgram, "uPhoto"), 1)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, maskTex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(photoProgram, "uMask"), 2)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[3])
        GLES20.glUniform1i(GLES20.glGetUniformLocation(photoProgram, "uClock"), 3)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun bindQuad(prog: Int) {
        val posLoc = GLES20.glGetAttribLocation(prog, "aPos")
        val texLoc = GLES20.glGetAttribLocation(prog, "aTexCoord")
        quadVertices.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        quadVertices.position(2)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
    }

    private fun setupVideoPlayer() {
        releaseVideo()
        val videoFile = File(context.filesDir, "bg_video.mp4")
        if (!videoFile.exists() || videoSurface == null) { useVideoBg = false; loadTextures(); return }
        try {
            mediaPlayer = MediaPlayer().apply {
                setDataSource(videoFile.absolutePath); setSurface(videoSurface)
                isLooping = true; setVolume(0f, 0f)
                setOnVideoSizeChangedListener { _, vw, vh -> if (vw > 0 && vh > 0) videoRatio = vw.toFloat() / vh.toFloat() }
                prepare(); start()
            }
        } catch (_: Exception) { useVideoBg = false; loadTextures() }
    }

    private fun updateClockTexture() {
        val cw = 720
        val ch = (cw / screenRatio).toInt().coerceIn(720, 1680)
        val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp); canvas.drawColor(Color.TRANSPARENT)
        ClockStyleRenderer.drawClock(canvas, cw, ch, clockConfig, context = context)
        uploadTexture(textures[3], bmp); bmp.recycle()
    }

    private fun loadTextures() {
        val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }

        // Lockscreen textures
        val photoFile = File(context.filesDir, "photo.png")
        val depthFile = File(context.filesDir, "depth.png")
        val bgFile = File(context.filesDir, "bg.png")
        if (photoFile.exists() && depthFile.exists()) {
            val photoBmp = BitmapFactory.decodeFile(photoFile.absolutePath, opts)
            val depthBmp = BitmapFactory.decodeFile(depthFile.absolutePath, opts)
            val bgBmp = if (bgFile.exists()) BitmapFactory.decodeFile(bgFile.absolutePath, opts) else null
            if (photoBmp != null && depthBmp != null) {
                lockRatio = photoBmp.width.toFloat() / photoBmp.height.toFloat()
                uploadTexture(textures[0], bgBmp ?: photoBmp)
                uploadTexture(textures[1], photoBmp)
                uploadTexture(textures[2], depthBmp)
            }
            bgBmp?.recycle(); photoBmp?.recycle(); depthBmp?.recycle()
        }

        // Homescreen textures (if separate home wallpaper exists)
        val hPhotoFile = File(context.filesDir, "home_photo.png")
        val hDepthFile = File(context.filesDir, "home_depth.png")
        val hBgFile = File(context.filesDir, "home_bg.png")
        if (hPhotoFile.exists() && hDepthFile.exists()) {
            val hp = BitmapFactory.decodeFile(hPhotoFile.absolutePath, opts)
            val hd = BitmapFactory.decodeFile(hDepthFile.absolutePath, opts)
            val hb = if (hBgFile.exists()) BitmapFactory.decodeFile(hBgFile.absolutePath, opts) else null
            if (hp != null && hd != null) {
                homeRatio = hp.width.toFloat() / hp.height.toFloat()
                uploadTexture(homeTextures[0], hb ?: hp)
                uploadTexture(homeTextures[1], hp)
                uploadTexture(homeTextures[2], hd)
                hasHomeTextures = true
            } else {
                hasHomeTextures = false
            }
            hb?.recycle(); hp?.recycle(); hd?.recycle()
        } else {
            hasHomeTextures = false
        }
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
        GLES20.glShaderSource(shader, code); GLES20.glCompileShader(shader)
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
