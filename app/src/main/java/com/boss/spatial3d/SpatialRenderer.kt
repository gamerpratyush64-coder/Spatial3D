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
import android.os.SystemClock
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

    @Volatile var clockConfig = ClockConfig()
    @Volatile var transitionConfig = TransitionConfig()
    @Volatile var targetClockAlpha = 0f
    @Volatile var clockAlpha = 0f
    @Volatile var needsClockRedraw = true

    // 0f = Lockscreen, 1f = Homescreen
    @Volatile var targetTransition = 0f
    @Volatile var transitionProgress = 0f
    private var lastFrameMs = 0L

    private var dualProgram = 0
    private var videoProgram = 0
    private val textures = IntArray(5)       // 0=lockBg, 1=lockPhoto, 2=lockMask, 3=behindOverlay, 4=frontOverlay
    private val homeTextures = IntArray(3)   // 0=homeBg, 1=homePhoto, 2=homeMask
    private var hasLockTextures = false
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
        varying vec2 vScreenUV;
        void main() {
            gl_Position = vec4(aPos, 0.0, 1.0);
            vScreenUV = aTexCoord;
        }
    """.trimIndent()

    // Dual-layer GPU shader: renders Lockscreen 3D + Flux Clock AND Homescreen 3D with smooth transitions
    private val dualFragmentShader = """
        precision mediump float;
        uniform sampler2D uLockBg;
        uniform sampler2D uLockPhoto;
        uniform sampler2D uLockMask;
        uniform sampler2D uClock;
        uniform sampler2D uFrontOverlay;
        uniform sampler2D uHomeBg;
        uniform sampler2D uHomePhoto;
        uniform sampler2D uHomeMask;

        uniform vec2 uLockScale;
        uniform vec2 uHomeScale;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uClockAlpha;
        uniform float uClockBehind;

        uniform float uTrans;        // 0.0 = Lockscreen, 1.0 = Homescreen
        uniform float uTransMode;    // 0=Crossfade, 1=ZoomDive, 2=SlideUp, 3=RadialWipe, 4=BlurMorph, 5=SplitCurtain
        uniform float uTransZoom;
        uniform vec2 uTransSlide;
        uniform float uTransBlur;
        uniform float uHasDual;

        varying vec2 vScreenUV;

        vec3 sampleLock(vec2 screenUV) {
            vec2 texUV = (screenUV - 0.5) * uLockScale + 0.5;
            vec2 uv = (texUV - 0.5) / uZoom + 0.5;
            vec2 bgUV = clamp(uv + uOffset * vec2(uIntensity * 0.30, uIntensity * 0.18), 0.001, 0.999);
            vec2 clockUV = clamp(screenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);
            vec2 fgUV = clamp(uv - uOffset * vec2(uIntensity * 0.62, uIntensity * 0.38), 0.001, 0.999);
            vec2 shadowUV = clamp(fgUV + uOffset * vec2(uIntensity * 0.14, uIntensity * 0.09), 0.001, 0.999);

            vec3 bgColor = texture2D(uLockBg, bgUV).rgb;
            vec4 behindTex = texture2D(uClock, clockUV);
            vec4 frontTex = texture2D(uFrontOverlay, clockUV);
            vec3 fgColor = texture2D(uLockPhoto, fgUV).rgb;
            float fgAlpha = smoothstep(0.08, 0.92, texture2D(uLockMask, fgUV).r);
            float shadowMask = texture2D(uLockMask, shadowUV).r;

            float bAlpha = behindTex.a * uClockAlpha;
            vec3 midLayer = bgColor * (1.0 - bAlpha) + behindTex.rgb * uClockAlpha;
            vec3 shadedMid = mix(midLayer, midLayer * 0.88, shadowMask * (1.0 - fgAlpha) * 0.32);
            vec3 scene = mix(shadedMid, fgColor, fgAlpha);

            float fAlpha = frontTex.a * uClockAlpha;
            return scene * (1.0 - fAlpha) + frontTex.rgb * uClockAlpha;
        }

        vec3 sampleHome(vec2 screenUV) {
            vec2 texUV = (screenUV - 0.5) * uHomeScale + 0.5;
            vec2 uv = (texUV - 0.5) / uZoom + 0.5;
            vec2 bgUV = clamp(uv + uOffset * vec2(uIntensity * 0.30, uIntensity * 0.18), 0.001, 0.999);
            vec2 fgUV = clamp(uv - uOffset * vec2(uIntensity * 0.62, uIntensity * 0.38), 0.001, 0.999);
            vec2 shadowUV = clamp(fgUV + uOffset * vec2(uIntensity * 0.14, uIntensity * 0.09), 0.001, 0.999);

            vec3 bgColor = texture2D(uHomeBg, bgUV).rgb;
            vec3 fgColor = texture2D(uHomePhoto, fgUV).rgb;
            float fgAlpha = smoothstep(0.08, 0.92, texture2D(uHomeMask, fgUV).r);
            float shadowMask = texture2D(uHomeMask, shadowUV).r;

            vec3 shadedBg = mix(bgColor, bgColor * 0.88, shadowMask * (1.0 - fgAlpha) * 0.32);
            return mix(shadedBg, fgColor, fgAlpha);
        }

        void main() {
            if (uHasDual < 0.5 || uTrans <= 0.001) {
                gl_FragColor = vec4(sampleLock(vScreenUV), 1.0);
                return;
            }
            if (uTrans >= 0.999) {
                gl_FragColor = vec4(sampleHome(vScreenUV), 1.0);
                return;
            }

            float t = uTrans * uTrans * (3.0 - 2.0 * uTrans); // smoothstep ease
            vec3 finalColor;

            if (uTransMode < 0.5) {
                // 0: Crossfade
                finalColor = mix(sampleLock(vScreenUV), sampleHome(vScreenUV), t);
            } else if (uTransMode < 1.5) {
                // 1: Zoom Dive (OxygenOS / HyperOS style)
                float z = max(0.08, uTransZoom);
                vec2 lockUV = (vScreenUV - 0.5) / (1.0 + t * z) + 0.5 + uTransSlide * t * 0.2;
                vec2 homeUV = (vScreenUV - 0.5) * (1.0 + (1.0 - t) * z * 0.65) + 0.5;
                finalColor = mix(sampleLock(clamp(lockUV, 0.001, 0.999)), sampleHome(clamp(homeUV, 0.001, 0.999)), t);
            } else if (uTransMode < 2.5) {
                // 2: Slide Up
                vec2 lockUV = vScreenUV + vec2(uTransSlide.x * t, t);
                vec2 homeUV = (vScreenUV - 0.5) * (1.0 + (1.0 - t) * 0.08) + 0.5;
                if (lockUV.y <= 1.0 && lockUV.y >= 0.0) {
                    vec3 lCol = sampleLock(clamp(lockUV, 0.001, 0.999));
                    vec3 hCol = sampleHome(clamp(homeUV, 0.001, 0.999));
                    finalColor = mix(lCol, hCol, smoothstep(0.75, 1.0, t));
                } else {
                    finalColor = sampleHome(clamp(homeUV, 0.001, 0.999));
                }
            } else if (uTransMode < 3.5) {
                // 3: Radial Wipe (Circular reveal from center)
                float d = length((vScreenUV - 0.5) * vec2(0.65, 1.0));
                float edge = t * 0.92;
                float mask = smoothstep(edge - 0.08, edge + 0.08, d);
                finalColor = mix(sampleHome(vScreenUV), sampleLock(vScreenUV), mask);
            } else if (uTransMode < 4.5) {
                // 4: Blur & Morph
                float b = sin(t * 3.14159) * (0.014 + uTransBlur * 0.02);
                vec3 lCol = (sampleLock(clamp(vScreenUV + vec2(b, 0.0), 0.001, 0.999)) +
                             sampleLock(clamp(vScreenUV - vec2(b, 0.0), 0.001, 0.999)) +
                             sampleLock(clamp(vScreenUV + vec2(0.0, b), 0.001, 0.999)) +
                             sampleLock(clamp(vScreenUV - vec2(0.0, b), 0.001, 0.999))) * 0.25;
                vec3 hCol = (sampleHome(clamp(vScreenUV + vec2(b, 0.0), 0.001, 0.999)) +
                             sampleHome(clamp(vScreenUV - vec2(b, 0.0), 0.001, 0.999)) +
                             sampleHome(clamp(vScreenUV + vec2(0.0, b), 0.001, 0.999)) +
                             sampleHome(clamp(vScreenUV - vec2(0.0, b), 0.001, 0.999))) * 0.25;
                finalColor = mix(lCol, hCol, t);
            } else {
                // 5: Split Curtain
                float dx = abs(vScreenUV.x - 0.5);
                float split = t * 0.55;
                float mask = smoothstep(split - 0.04, split + 0.04, dx);
                vec2 shiftedLockUV = vec2(
                    vScreenUV.x < 0.5 ? vScreenUV.x + split : vScreenUV.x - split,
                    vScreenUV.y
                );
                finalColor = mix(sampleHome(vScreenUV), sampleLock(clamp(shiftedLockUV, 0.001, 0.999)), mask);
            }

            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    private val videoFragmentShader = """
        #extension GL_OES_EGL_image_external : require
        precision mediump float;
        uniform samplerExternalOES uVideoBg;
        uniform sampler2D uClock;
        uniform sampler2D uFrontOverlay;
        uniform vec2 uScale;
        uniform vec2 uOffset;
        uniform float uIntensity;
        uniform float uZoom;
        uniform float uClockAlpha;
        varying vec2 vScreenUV;

        void main() {
            vec2 texUV = (vScreenUV - 0.5) * uScale + 0.5;
            vec2 uv = (texUV - 0.5) / uZoom + 0.5;
            vec2 vidUV = clamp(uv + uOffset * vec2(uIntensity * 0.35, uIntensity * 0.22), 0.001, 0.999);
            vec2 clockUV = clamp(vScreenUV - uOffset * vec2(uIntensity * 0.16, uIntensity * 0.10), 0.001, 0.999);

            vec3 bgColor = texture2D(uVideoBg, vidUV).rgb;
            vec4 behindTex = texture2D(uClock, clockUV);
            vec4 frontTex = texture2D(uFrontOverlay, clockUV);
            float bAlpha = behindTex.a * uClockAlpha;
            vec3 midColor = bgColor * (1.0 - bAlpha) + behindTex.rgb * uClockAlpha;
            float fAlpha = frontTex.a * uClockAlpha;
            vec3 finalColor = midColor * (1.0 - fAlpha) + frontTex.rgb * uClockAlpha;
            gl_FragColor = vec4(finalColor, 1.0);
        }
    """.trimIndent()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.05f, 0.06f, 0.08f, 1f)
        dualProgram = createProgram(vertexShaderCode, dualFragmentShader)
        videoProgram = createProgram(vertexShaderCode, videoFragmentShader)
        GLES20.glGenTextures(5, textures, 0)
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
        lastFrameMs = SystemClock.uptimeMillis()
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
        val nowMs = SystemClock.uptimeMillis()
        val dtMs = (nowMs - lastFrameMs).coerceIn(1L, 80L)
        lastFrameMs = nowMs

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

        // Smooth transition animation driven by configured durationMs
        val dur = transitionConfig.durationMs.coerceIn(200, 2000).toFloat()
        val step = dtMs / dur
        val tDiff = targetTransition - transitionProgress
        transitionProgress = if (abs(tDiff) <= step) targetTransition else transitionProgress + (if (tDiff > 0f) step else -step)

        val cDiff = targetClockAlpha - clockAlpha
        clockAlpha = if (abs(cDiff) < 0.01f) targetClockAlpha else clockAlpha + cDiff * 0.22f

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
            GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[4])
            GLES20.glUniform1i(GLES20.glGetUniformLocation(videoProgram, "uFrontOverlay"), 2)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            return
        }

        if (!hasLockTextures) return

        GLES20.glUseProgram(dualProgram)
        bindQuad(dualProgram)

        val lScaleX = if (lockRatio > screenRatio) screenRatio / lockRatio else 1f
        val lScaleY = if (lockRatio < screenRatio) lockRatio / screenRatio else 1f
        val hScaleX = if (homeRatio > screenRatio) screenRatio / homeRatio else 1f
        val hScaleY = if (homeRatio < screenRatio) homeRatio / screenRatio else 1f

        GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uLockScale"), lScaleX, lScaleY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uHomeScale"), hScaleX, hScaleY)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uOffset"), tiltX, tiltY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uIntensity"), intensity)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uZoom"), effectiveZoom)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uClockAlpha"), if (hasClockOrText) clockAlpha else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uClockBehind"), if (clockConfig.behindSubject) 1f else 0f)

        val dualEnabled = useSeparateHome && hasHomeTextures
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uHasDual"), if (dualEnabled) 1f else 0f)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTrans"), transitionProgress)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTransMode"), transitionConfig.mode.toFloat())
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTransZoom"), transitionConfig.zoomAmount)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(dualProgram, "uTransSlide"), transitionConfig.slideX, transitionConfig.slideY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(dualProgram, "uTransBlur"), transitionConfig.blurStrength)

        bindTex(0, textures[0], "uLockBg")
        bindTex(1, textures[1], "uLockPhoto")
        bindTex(2, textures[2], "uLockMask")
        bindTex(3, textures[3], "uClock")
        bindTex(4, if (hasHomeTextures) homeTextures[0] else textures[0], "uHomeBg")
        bindTex(5, if (hasHomeTextures) homeTextures[1] else textures[1], "uHomePhoto")
        bindTex(6, if (hasHomeTextures) homeTextures[2] else textures[2], "uHomeMask")
        bindTex(7, textures[4], "uFrontOverlay")

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun bindTex(unit: Int, texId: Int, uniformName: String) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(dualProgram, uniformName), unit)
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

        val behindBmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val behindCanvas = Canvas(behindBmp); behindCanvas.drawColor(Color.TRANSPARENT)
        ClockStyleRenderer.drawLayer(behindCanvas, cw, ch, clockConfig, behindPass = true, context = context)
        uploadTexture(textures[3], behindBmp)
        behindBmp.recycle()

        val frontBmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val frontCanvas = Canvas(frontBmp); frontCanvas.drawColor(Color.TRANSPARENT)
        ClockStyleRenderer.drawLayer(frontCanvas, cw, ch, clockConfig, behindPass = false, context = context)
        uploadTexture(textures[4], frontBmp)
        frontBmp.recycle()
    }

    private fun loadTextures() {
        val opts = BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }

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
                hasLockTextures = true
            }
            bgBmp?.recycle(); photoBmp?.recycle(); depthBmp?.recycle()
        } else {
            hasLockTextures = false
        }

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
            } else hasHomeTextures = false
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
