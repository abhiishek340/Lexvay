package com.lexvay.document;

import java.awt.geom.Point2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.contentstream.PDFStreamEngine;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.OperatorProcessor;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSNumber;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.state.PDGraphicsState;
import org.apache.pdfbox.util.Matrix;

/**
 * The filled rectangles a page draws, in the order it draws them, so that {@link PdfTextLayer} can tell what a glyph is painted
 * on and whether something was painted over it later (SEC-11, D-825). Only rectangles built with {@code re} and painted by a
 * fill operator count, and only when the fill is opaque and a plain device colour. A curve, a shading, an image or a pattern
 * is not read, so the background of such a glyph is the paper. One instance serves one page.
 */
final class PageFills {

    /** A fill is opaque at this alpha or more. */
    static final double OPAQUE = 0.95;

    private record Fill(float minX, float minY, float maxX, float maxY, int rgb, long order) {

        boolean contains(float x, float y) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY;
        }
    }

    @FunctionalInterface
    private interface Action {
        void run(Operator operator, List<COSBase> operands) throws IOException;
    }

    private static final class Op extends OperatorProcessor {

        private final String name;
        private final Action action;

        Op(PDFStreamEngine engine, String name, Action action) {
            super(engine);
            this.name = name;
            this.action = action;
        }

        @Override
        public void process(Operator operator, List<COSBase> operands) throws IOException {
            action.run(operator, operands);
        }

        @Override
        public String getName() {
            return name;
        }
    }

    private final PDFStreamEngine engine;
    private final List<Fill> fills = new ArrayList<>();
    private final List<float[]> path = new ArrayList<>();
    private long clock;

    PageFills(PDFStreamEngine engine) {
        this.engine = engine;
        engine.addOperator(new Op(engine, "re", (operator, operands) -> appendRectangle(operands)));
        for (String paint : List.of("f", "F", "f*", "B", "B*", "b", "b*")) {
            engine.addOperator(new Op(engine, paint, (operator, operands) -> fillPath()));
        }
        for (String end : List.of("n", "S", "s")) {
            engine.addOperator(new Op(engine, end, (operator, operands) -> path.clear()));
        }
    }

    /** The next position in the page's drawing order, for a glyph or a fill. */
    long tick() {
        return ++clock;
    }

    /** The colour a glyph drawn at this position and time sits on: the last opaque fill before it that contains the point, else the paper. */
    int backgroundAt(float x, float y, long order) {
        for (int i = fills.size() - 1; i >= 0; i--) {
            Fill fill = fills.get(i);
            if (fill.order() < order && fill.contains(x, y)) {
                return fill.rgb();
            }
        }
        return PdfTextLayer.PAPER;
    }

    /** True when an opaque filled rectangle drawn after the glyph contains its point. */
    boolean paintedOver(float x, float y, long order) {
        return fills.stream().anyMatch(fill -> fill.order() > order && fill.contains(x, y));
    }

    private void appendRectangle(List<COSBase> operands) {
        if (operands.size() < 4 || !operands.stream().limit(4).allMatch(COSNumber.class::isInstance)) {
            return;
        }
        float x = ((COSNumber) operands.get(0)).floatValue();
        float y = ((COSNumber) operands.get(1)).floatValue();
        float w = ((COSNumber) operands.get(2)).floatValue();
        float h = ((COSNumber) operands.get(3)).floatValue();
        Matrix ctm = engine.getGraphicsState().getCurrentTransformationMatrix();
        PDRectangle crop = engine.getCurrentPage().getCropBox();
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (float[] corner : new float[][] {{x, y}, {x + w, y}, {x, y + h}, {x + w, y + h}}) {
            Point2D.Float p = ctm.transformPoint(corner[0], corner[1]);
            minX = Math.min(minX, p.x - crop.getLowerLeftX());
            maxX = Math.max(maxX, p.x - crop.getLowerLeftX());
            minY = Math.min(minY, p.y - crop.getLowerLeftY());
            maxY = Math.max(maxY, p.y - crop.getLowerLeftY());
        }
        path.add(new float[] {minX, minY, maxX, maxY});
    }

    private void fillPath() {
        PDGraphicsState state = engine.getGraphicsState();
        if (state.getNonStrokeAlphaConstant() >= OPAQUE) {
            PdfTextLayer.rgb(state.getNonStrokingColor()).ifPresent(rgb -> path.forEach(rectangle ->
                    fills.add(new Fill(rectangle[0], rectangle[1], rectangle[2], rectangle[3], rgb, tick()))));
        }
        path.clear();
    }
}
