package com.quartermark.app;

import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

final class RoundedOutline {
    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DY = {0, 1, 0, -1};
    private static final int[] TURN_ORDER = {1, 0, 3, 2};

    private RoundedOutline() { }

    static void trace(Path outline, List<Rect> rectangles, float outerRadius, float innerRadius) {
        outline.rewind();
        outline.setFillType(Path.FillType.EVEN_ODD);
        TreeSet<Integer> columns = new TreeSet<>();
        TreeSet<Integer> rows = new TreeSet<>();
        for (Rect rectangle : rectangles) {
            if (rectangle.isEmpty()) continue;
            columns.add(rectangle.left);
            columns.add(rectangle.right);
            rows.add(rectangle.top);
            rows.add(rectangle.bottom);
        }
        if (columns.isEmpty()) return;
        int[] xs = columns.stream().mapToInt(Integer::intValue).toArray();
        int[] ys = rows.stream().mapToInt(Integer::intValue).toArray();
        boolean[][] filled = new boolean[ys.length - 1][xs.length - 1];
        for (Rect rectangle : rectangles) {
            if (rectangle.isEmpty()) continue;
            int left = Arrays.binarySearch(xs, rectangle.left);
            int right = Arrays.binarySearch(xs, rectangle.right);
            int top = Arrays.binarySearch(ys, rectangle.top);
            int bottom = Arrays.binarySearch(ys, rectangle.bottom);
            for (int y = top; y < bottom; y++) Arrays.fill(filled[y], left, right, true);
        }

        // Each bit represents an exposed, clockwise edge leaving a grid vertex.
        int[][] exits = new int[ys.length][xs.length];
        for (int y = 0; y < filled.length; y++) {
            for (int x = 0; x < filled[y].length; x++) {
                if (!filled[y][x]) continue;
                if (y == 0 || !filled[y - 1][x]) exits[y][x] |= 1;
                if (x + 1 == filled[y].length || !filled[y][x + 1]) exits[y][x + 1] |= 2;
                if (y + 1 == filled.length || !filled[y + 1][x]) exits[y + 1][x + 1] |= 4;
                if (x == 0 || !filled[y][x - 1]) exits[y + 1][x] |= 8;
            }
        }
        for (int y = 0; y < exits.length; y++) {
            for (int x = 0; x < exits[y].length; x++) {
                while (exits[y][x] != 0) {
                    List<Point> boundary = follow(exits, xs, ys, x, y);
                    round(outline, corners(boundary), outerRadius, innerRadius);
                }
            }
        }
    }

    private static List<Point> follow(int[][] exits, int[] xs, int[] ys, int startX, int startY) {
        List<Point> boundary = new ArrayList<>();
        int x = startX;
        int y = startY;
        int edge = Integer.numberOfTrailingZeros(exits[y][x]);
        while (edge >= 0) {
            boundary.add(new Point(xs[x], ys[y]));
            exits[y][x] &= ~(1 << edge);
            x += DX[edge];
            y += DY[edge];
            if (x == startX && y == startY) break;
            edge = nextEdge(exits[y][x], edge);
        }
        return boundary;
    }

    private static int nextEdge(int exits, int incoming) {
        for (int turn : TURN_ORDER) {
            int edge = (incoming + turn) % 4;
            if ((exits & (1 << edge)) != 0) return edge;
        }
        return -1;
    }

    private static List<Point> corners(List<Point> boundary) {
        List<Point> corners = new ArrayList<>();
        int count = boundary.size();
        for (int i = 0; i < count; i++) {
            Point before = boundary.get((i + count - 1) % count);
            Point here = boundary.get(i);
            Point after = boundary.get((i + 1) % count);
            boolean straight = (before.x == here.x && here.x == after.x)
                    || (before.y == here.y && here.y == after.y);
            if (!straight) corners.add(here);
        }
        return corners;
    }

    private static void round(Path outline, List<Point> corners, float outerRadius, float innerRadius) {
        int count = corners.size();
        if (count < 3) return;
        for (int i = 0; i < count; i++) {
            Point before = corners.get((i + count - 1) % count);
            Point here = corners.get(i);
            Point after = corners.get((i + 1) % count);
            int inX = here.x - before.x;
            int inY = here.y - before.y;
            int outX = after.x - here.x;
            int outY = after.y - here.y;
            float inLength = Math.abs(inX) + Math.abs(inY);
            float outLength = Math.abs(outX) + Math.abs(outY);
            boolean concave = inX * outY - inY * outX < 0;
            float radius = Math.min(concave ? innerRadius : outerRadius, Math.min(inLength, outLength) / 2f);
            float fromX = here.x - inX * radius / inLength;
            float fromY = here.y - inY * radius / inLength;
            if (i == 0) outline.moveTo(fromX, fromY);
            else outline.lineTo(fromX, fromY);
            outline.quadTo(here.x, here.y, here.x + outX * radius / outLength, here.y + outY * radius / outLength);
        }
        outline.close();
    }
}
