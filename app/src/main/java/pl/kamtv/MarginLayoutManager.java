package pl.kamtv;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/** Keeps the focused row at least {@link #MARGIN} rows away from the list edges, without animation. */
public class MarginLayoutManager extends LinearLayoutManager {
    static final int MARGIN = 2;

    public MarginLayoutManager(Context c) { super(c); }

    @Override
    public boolean requestChildRectangleOnScreen(RecyclerView parent, View child, Rect rect,
                                                 boolean immediate, boolean focusedChildVisible) {
        int h = child.getHeight();
        if (h == 0) return super.requestChildRectangleOnScreen(parent, child, rect, immediate, focusedChildVisible);
        int top = getDecoratedTop(child), bottom = getDecoratedBottom(child);
        int minTop = getPaddingTop() + MARGIN * h;
        int maxBottom = getHeight() - getPaddingBottom() - MARGIN * h;
        int dy = 0;
        if (top < minTop) dy = top - minTop;
        else if (bottom > maxBottom) dy = bottom - maxBottom;
        if (dy != 0) { parent.scrollBy(0, dy); return true; }
        return false;
    }

    /** Puts position near the top margin, then returns its view if laid out. */
    public void jumpTo(int position, int rowHeight) {
        scrollToPositionWithOffset(position, MARGIN * rowHeight);
    }
}
