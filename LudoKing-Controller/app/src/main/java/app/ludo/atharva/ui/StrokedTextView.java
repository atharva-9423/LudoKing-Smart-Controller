package app.ludo.atharva.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.text.TextPaint;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatTextView;

/**
 * TextView that draws a crisp black outline stroke around its text before filling.
 */
public class StrokedTextView extends AppCompatTextView {

    private float strokeWidthPx;
    private boolean isDrawingStroke = false;

    public StrokedTextView(Context context) {
        super(context);
        init();
    }

    public StrokedTextView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public StrokedTextView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        strokeWidthPx = 3.0f * getResources().getDisplayMetrics().density;
    }

    @Override
    public void invalidate() {
        if (isDrawingStroke) return;
        super.invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        ColorStateList originalColors = getTextColors();
        TextPaint paint = getPaint();

        isDrawingStroke = true;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeMiter(10f);
        paint.setStrokeWidth(strokeWidthPx);
        setTextColor(Color.BLACK);
        super.onDraw(canvas);

        paint.setStyle(Paint.Style.FILL);
        setTextColor(originalColors);
        isDrawingStroke = false;
        super.onDraw(canvas);
    }
}
