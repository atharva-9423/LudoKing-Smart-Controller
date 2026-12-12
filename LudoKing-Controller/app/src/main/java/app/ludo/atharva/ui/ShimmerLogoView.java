package app.ludo.atharva.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

/**
 * ImageView that renders a looping diagonal shimmer sweep from top-left to bottom-right
 * masked strictly to the non-transparent pixels of the logo drawable.
 */
public class ShimmerLogoView extends AppCompatImageView {

    private static final long CYCLE_DURATION_MS = 3200L;
    private static final float SWEEP_FRACTION = 0.62f;

    private final Paint shimmerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shaderMatrix = new Matrix();
    private LinearGradient shimmerGradient;
    private float bandWidth = 120f;
    private float progress = 0f;
    private ValueAnimator animator;

    public ShimmerLogoView(@NonNull Context context) {
        super(context);
        init();
    }

    public ShimmerLogoView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ShimmerLogoView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        shimmerPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            bandWidth = Math.max(w, h) * 0.36f;
            shimmerGradient = new LinearGradient(
                    0f, 0f, bandWidth, bandWidth,
                    new int[]{0x00FFFFFF, 0x26FFFFFF, 0xB8FFFFFF, 0x26FFFFFF, 0x00FFFFFF},
                    new float[]{0.0f, 0.25f, 0.5f, 0.75f, 1.0f},
                    Shader.TileMode.CLAMP);
            shimmerPaint.setShader(shimmerGradient);
        } else {
            shimmerGradient = null;
            shimmerPaint.setShader(null);
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0 || shimmerGradient == null || progress > SWEEP_FRACTION) {
            super.onDraw(canvas);
            return;
        }

        int saveCount = canvas.saveLayer(0f, 0f, w, h, null);
        super.onDraw(canvas);

        float sweep = progress / SWEEP_FRACTION;
        float startT = -bandWidth;
        float endT = (w + h) * 0.5f;
        float t = startT + (endT - startT) * sweep;
        shaderMatrix.setTranslate(t, t);
        shimmerGradient.setLocalMatrix(shaderMatrix);
        canvas.drawRect(0f, 0f, w, h, shimmerPaint);

        canvas.restoreToCount(saveCount);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startShimmer();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopShimmer();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            startShimmer();
        } else {
            stopShimmer();
        }
    }

    private void startShimmer() {
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(CYCLE_DURATION_MS);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.RESTART);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(anim -> {
                progress = (float) anim.getAnimatedValue();
                invalidate();
            });
        }
        if (!animator.isStarted()) {
            animator.start();
        }
    }

    private void stopShimmer() {
        if (animator != null) {
            animator.cancel();
        }
    }
}
