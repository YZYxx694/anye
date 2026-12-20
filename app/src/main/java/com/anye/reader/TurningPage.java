package com.anye.reader;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

final class TurningPage extends FrameLayout {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path fold = new Path();
    private final int paper;
    private Bitmap snapshot;
    private ValueAnimator animation;
    private float progress;
    private int direction = 1;

    TurningPage(Context context, int paper) {
        super(context);
        this.paper = paper;
    }

    void pull(int direction, float progress) {
        if (getWidth() == 0 || getHeight() == 0) return;
        this.direction = direction;
        this.progress = Math.max(0, Math.min(1, progress));
        if (snapshot == null) {
            View content = getChildAt(0);
            if (content == null) return;
            float scale = Math.min(1f, 1280f / Math.max(getWidth(), getHeight()));
            snapshot = Bitmap.createBitmap(Math.max(1, Math.round(getWidth() * scale)),
                    Math.max(1, Math.round(getHeight() * scale)), Bitmap.Config.ARGB_8888);
            snapshot.eraseColor(paper);
            Canvas canvas = new Canvas(snapshot);
            canvas.scale(scale, scale);
            content.draw(canvas);
        }
        invalidate();
    }

    void finish(boolean commit, Runnable settled) {
        if (snapshot == null) {
            settled.run();
            return;
        }
        animation = ValueAnimator.ofFloat(progress, commit ? 1f : 0f);
        animation.setInterpolator(new DecelerateInterpolator());
        animation.setDuration(commit ? 240 : 175);
        animation.addUpdateListener(value -> {
            progress = (float) value.getAnimatedValue();
            invalidate();
        });
        animation.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator ended) {
                animation = null;
                settled.run();
                clearFold();
            }
        });
        animation.start();
    }

    void clearFold() {
        if (animation != null) {
            animation.removeAllListeners();
            animation.cancel();
            animation = null;
        }
        snapshot = null;
        progress = 0;
        invalidate();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (snapshot == null || progress <= 0) return;

        float width = getWidth(), height = getHeight();
        float curl = width * .24f * (float) Math.sin(Math.PI * progress);
        float hinge = width * (1f - progress);
        float top = hinge + curl * .12f;
        float bottom = hinge - curl * .28f;
        float tip = curl * .95f;
        int save = canvas.save();
        if (direction < 0) {
            canvas.translate(width, 0);
            canvas.scale(-1, 1);
        }

        fold.reset();
        fold.moveTo(top, 0);
        fold.cubicTo(hinge, height * .35f, hinge + curl * .12f, height * .72f, bottom, height);
        fold.lineTo(width, height);
        fold.lineTo(width, 0);
        fold.close();
        paint.setColor(paper);
        canvas.drawPath(fold, paint);

        if (curl > .5f) {
            paint.setShader(new LinearGradient(hinge, 0, hinge + curl * .85f, 0,
                    0x55000000, 0x00000000, Shader.TileMode.CLAMP));
            canvas.drawPath(fold, paint);
            paint.setShader(null);

            fold.reset();
            fold.moveTo(top, 0);
            fold.cubicTo(hinge, height * .35f, hinge + curl * .12f, height * .72f, bottom, height);
            fold.quadTo(bottom - tip * .56f, height * .94f, bottom - tip, height * .86f);
            fold.cubicTo(top - tip * 1.03f, height * .64f, top - tip * .40f,
                    height * .34f, top - tip * .62f, 0);
            fold.close();
            int face = canvas.save();
            canvas.clipPath(fold);
            paint.setColor(paper);
            canvas.drawPath(fold, paint);

            // A faint reversed impression of the printed side appears on the fold.
            canvas.translate(hinge * 2f, 0);
            canvas.scale(-1, 1);
            if (direction < 0) {
                canvas.translate(width, 0);
                canvas.scale(-1, 1);
            }
            paint.setAlpha(28);
            canvas.drawBitmap(snapshot, null, new RectF(0, 0, width, height), paint);
            canvas.restoreToCount(face);
            paint.setAlpha(255);
            paint.setShader(new LinearGradient(hinge - curl, 0, hinge + curl * .20f, 0,
                    new int[]{0x29000000, 0x26ffffff, 0x66000000},
                    new float[]{0f, .52f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawPath(fold, paint);
            paint.setShader(null);
        }
        canvas.restoreToCount(save);
    }
}
