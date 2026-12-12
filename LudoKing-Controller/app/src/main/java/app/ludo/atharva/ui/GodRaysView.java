package app.ludo.atharva.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Renders soft rotating radial god-rays spreading 360 degrees in all directions,
 * meant to sit behind reward icons such as the FREE treasure chest.
 */
public class GodRaysView extends View {

    private static final int RAY_COUNT = 12;
    private static final float RAY_HALF_ANGLE_DEG = 9.5f;
    private static final long ROTATION_DURATION_MS = 9000L;

    private final Paint rayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path rayPath = new Path();
    private float rotationDeg = 0f;
    private ValueAnimator animator;

    public GodRaysView(@NonNull Context context) {
        super(context);
    }

    public GodRaysView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
    }

    public GodRaysView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            rayPaint.setShader(null);
            glowPaint.setShader(null);
            return;
        }
        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float radius = Math.min(w, h) * 0.5f;

        rayPaint.setShader(new RadialGradient(
                cx, cy, radius,
                new int[]{0xE6FFF59D, 0x99FFD54F, 0x33FFCA28, 0x00FFCA28},
                new float[]{0.0f, 0.35f, 0.72f, 1.0f},
                Shader.TileMode.CLAMP));

        glowPaint.setShader(new RadialGradient(
                cx, cy, radius * 0.65f,
                new int[]{0x99FFF8B8, 0x44FFD54F, 0x00FFD54F},
                new float[]{0.0f, 0.55f, 1.0f},
                Shader.TileMode.CLAMP));

        rebuildRayPath(cx, cy, radius);
    }

    private void rebuildRayPath(float cx, float cy, float radius) {
        rayPath.reset();
        double halfRad = Math.toRadians(RAY_HALF_ANGLE_DEG);
        for (int i = 0; i < RAY_COUNT; i++) {
            double centerAngle = Math.toRadians(i * (360.0 / RAY_COUNT));
            double a1 = centerAngle - halfRad;
            double a2 = centerAngle + halfRad;
            rayPath.moveTo(cx, cy);
            rayPath.lineTo(
                    cx + (float) (Math.cos(a1) * radius),
                    cy + (float) (Math.sin(a1) * radius));
            rayPath.lineTo(
                    cx + (float) (Math.cos(a2) * radius),
                    cy + (float) (Math.sin(a2) * radius));
            rayPath.close();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w * 0.5f;
        float cy = h * 0.5f;
        float radius = Math.min(w, h) * 0.5f;

        canvas.drawCircle(cx, cy, radius * 0.65f, glowPaint);

        canvas.save();
        canvas.rotate(rotationDeg, cx, cy);
        canvas.drawPath(rayPath, rayPaint);
        canvas.restore();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startRays();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopRays();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            startRays();
        } else {
            stopRays();
        }
    }

    private void startRays() {
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 360f);
            animator.setDuration(ROTATION_DURATION_MS);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.RESTART);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(anim -> {
                rotationDeg = (float) anim.getAnimatedValue();
                invalidate();
            });
        }
        if (!animator.isStarted()) {
            animator.start();
        }
    }

    private void stopRays() {
        if (animator != null) {
            animator.cancel();
        }
    }
}
