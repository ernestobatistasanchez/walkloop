package com.ernesto.walkloop;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Offline 9:16 share graphic using only the explicitly selected logged walk. */
public final class StoryCard {
    private static final int DARK = Color.rgb(18,68,58);
    private static final int GREEN = Color.rgb(36,111,91);
    private static final int CREAM = Color.rgb(245,246,244);
    private static final int ORANGE = Color.rgb(244,129,71);
    private static final int MUTED = Color.rgb(196,221,210);
    private StoryCard() {}

    public static Bitmap render(Logic.Walk walk) {
        Bitmap bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bitmap);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        c.drawColor(DARK);
        p.setColor(GREEN);
        c.drawCircle(1080, 25, 420, p);
        c.drawCircle(0, 1820, 310, p);
        p.setColor(Color.rgb(28,85,72));
        c.drawRoundRect(new RectF(75, 500, 1005, 1475), 54, 54, p);
        // Original circular monogram: decorative logo, not a map or GPS route.
        p.setColor(CREAM); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(12);
        c.drawCircle(140, 275, 49, p);
        p.setStyle(Paint.Style.FILL); p.setColor(ORANGE);
        c.drawCircle(176, 236, 12, p);
        draw(c,p,"W",140,293,47,CREAM,true,Paint.Align.CENTER);
        draw(c,p,"WalkLoop",215,294,69,CREAM,true,Paint.Align.LEFT);
        draw(c,p,"WALK COMPLETE",540,410,40,ORANGE,true,Paint.Align.CENTER);
        draw(c,p,String.format(Locale.US,"%.1f",walk.km),540,785,225,CREAM,true,Paint.Align.CENTER);
        draw(c,p,"KILOMETRES LOGGED",540,878,40,MUTED,true,Paint.Align.CENTER);
        p.setColor(GREEN); c.drawRect(140,975,940,978,p);
        draw(c,p,String.format(Locale.US,"%d min",walk.minutes),540,1150,115,CREAM,true,Paint.Align.CENTER);
        draw(c,p,"DURATION LOGGED",540,1225,40,MUTED,true,Paint.Align.CENTER);
        draw(c,p,new SimpleDateFormat("d MMM yyyy",Locale.ENGLISH).format(new Date(walk.timeMillis)),540,1370,45,CREAM,false,Paint.Align.CENTER);
        draw(c,p,"Every walk counts.",540,1600,66,CREAM,true,Paint.Align.CENTER);
        draw(c,p,"WalkLoop · Get moving",540,1725,36,MUTED,false,Paint.Align.CENTER);
        return bitmap;
    }

    private static void draw(Canvas c, Paint p, String s, float x, float y, float size,
                             int color, boolean bold, Paint.Align align) {
        p.setStyle(Paint.Style.FILL); p.setColor(color); p.setTextSize(size);
        p.setTypeface(Typeface.create("sans-serif",bold ? Typeface.BOLD : Typeface.NORMAL));
        p.setTextAlign(align);
        float max = align == Paint.Align.CENTER ? 890 : 760;
        if (p.measureText(s)>max) p.setTextSize(size*max/p.measureText(s));
        c.drawText(s,x,y,p);
    }
}
