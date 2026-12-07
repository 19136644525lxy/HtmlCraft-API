package com.htmlcraft.api.style;

import java.util.Arrays;

/**
 * 计算后的样式，存储元素最终计算出的所有样式属性值。
 * 每个属性都有默认值，通过 {@link #DEFAULT} 静态常量提供默认参考。
 */
public class ComputedStyle {

    /** 显示类型 */
    public enum DisplayType {
        BLOCK, FLEX, INLINE, INLINE_BLOCK, GRID, NONE
    }

    /** 弹性布局方向 */
    public enum FlexDirection {
        ROW, COLUMN
    }

    /** 主轴对齐方式 */
    public enum JustifyContent {
        FLEX_START, CENTER, FLEX_END, SPACE_BETWEEN, SPACE_AROUND
    }

    /** 交叉轴对齐方式 */
    public enum AlignItems {
        FLEX_START, CENTER, FLEX_END, STRETCH
    }

    /** 文本对齐方式 */
    public enum TextAlign {
        LEFT, CENTER, RIGHT
    }

    /** 定位类型 */
    public enum PositionType {
        STATIC, RELATIVE, ABSOLUTE, FIXED
    }

    /** 溢出处理 */
    public enum Overflow {
        VISIBLE, HIDDEN, SCROLL, AUTO
    }

    /** 渐变方向 */
    public enum GradientDir {
        NONE, TO_BOTTOM, TO_TOP, TO_LEFT, TO_RIGHT
    }

    /** 行内垂直对齐 */
    public enum VerticalAlign {
        BASELINE, TOP, MIDDLE, BOTTOM
    }

    /** 线性渐变（2色），dir=NONE 表示不使用渐变 */
    public static class LinearGradient {
        public GradientDir dir = GradientDir.NONE;
        public int colorStart = 0;
        public int colorEnd = 0;

        public LinearGradient() {}
        public LinearGradient(GradientDir dir, int s, int e) {
            this.dir = dir; this.colorStart = s; this.colorEnd = e;
        }
    }

    /** BoxShadow（单层） */
    public static class BoxShadow {
        public int offsetX;
        public int offsetY;
        public int blur;   // 模拟为多圈扩张
        public int spread;
        public int color;

        public BoxShadow() {}
        public BoxShadow(int ox, int oy, int blur, int spread, int color) {
            this.offsetX = ox; this.offsetY = oy; this.blur = blur;
            this.spread = spread; this.color = color;
        }
    }

    /** 默认样式实例（只读，不可修改） */
    public static final ComputedStyle DEFAULT = new ComputedStyle(true);

    // ===== 颜色（ARGB 格式） =====
    private int color = 0xFFFFFFFF;            // 文字颜色，默认白色
    private int backgroundColor = 0x00000000;  // 背景颜色，默认透明
    private int borderColor = 0xFF000000;      // 边框颜色，默认黑色

    // ===== 尺寸（-1 表示 auto） =====
    private int width = -1;
    private int height = -1;

    // ===== 内外边距（上右下左顺序） =====
    private int[] padding = new int[4];
    private int[] margin = new int[4];

    // ===== 边框 =====
    private int borderWidth = 0;
    private final int[] borderWidths = new int[] { -1, -1, -1, -1 }; // 上/右/下/左，-1 表示沿用 borderWidth

    // ===== 布局 =====
    private DisplayType display = DisplayType.BLOCK;
    private FlexDirection flexDirection = FlexDirection.ROW;
    private JustifyContent justifyContent = JustifyContent.FLEX_START;
    private AlignItems alignItems = AlignItems.FLEX_START;
    private int gap = 0;
    private int gridColumns = 0;  // Grid 列数（0 = 非网格）

    // ===== 定位 & 溢出 =====
    private PositionType position = PositionType.STATIC;
    private Overflow overflowX = Overflow.VISIBLE;
    private Overflow overflowY = Overflow.VISIBLE;
    private int zIndex = 0;
    private int left = Integer.MIN_VALUE;   // Integer.MIN_VALUE 表示未设置
    private int top = Integer.MIN_VALUE;
    private int right = Integer.MIN_VALUE;
    private int bottom = Integer.MIN_VALUE;

    // ===== 视觉效果 =====
    private int borderRadius = 0;              // 统一圆角半径（像素）
    private LinearGradient linearGradient = new LinearGradient();
    private BoxShadow boxShadow = null;        // null 表示无阴影

    // ===== 文本 =====
    private int fontSize = 9; // MC 标准字体大小
    private TextAlign textAlign = TextAlign.LEFT;

    // ===== 透明度 =====
    private float opacity = 1.0f;

    // ===== 1.2 新增：行高 / 盒尺寸约束 / 盒模型 =====
    private int lineHeight = -1;               // -1 表示 normal（按字号自动）
    private int minWidth = -1;
    private int minHeight = -1;
    private int maxWidth = -1;
    private int maxHeight = -1;
    private boolean borderBox = false;          // box-sizing: border-box

    // ===== 1.2 新增：单边边框颜色（Integer.MIN_VALUE 表示沿用 borderColor） =====
    private int borderTopColor = Integer.MIN_VALUE;
    private int borderRightColor = Integer.MIN_VALUE;
    private int borderBottomColor = Integer.MIN_VALUE;
    private int borderLeftColor = Integer.MIN_VALUE;

    // ===== 1.2 新增：CSS 变量与“已声明属性”追踪（用于继承） =====
    private final java.util.Set<String> declared = new java.util.HashSet<>();
    private java.util.Map<String, String> customProperties = new java.util.HashMap<>();

    // ===== 1.3 新增：图片 / 变换 / 过渡 =====
    private String backgroundImage = null;     // url(...) 原文，null = 无图片背景
    private String backgroundSize = "fill";    // fill / contain / cover / none
    private String objectFit = "fill";         // img 的 object-fit
    private float transformTranslateX = 0f;    // 绘制期平移（不受布局影响）
    private float transformTranslateY = 0f;
    private float transformScale = 1f;
    private int transitionDuration = 0;        // ms，0 = 无过渡
    private java.util.Set<String> transitionProperties = new java.util.HashSet<>();
    private VerticalAlign verticalAlign = VerticalAlign.BASELINE;

    /** 只读标记，用于保护 DEFAULT 实例 */
    private final boolean readonly;

    /** 创建可写的默认样式实例 */
    public ComputedStyle() {
        this.readonly = false;
    }

    /** 私有构造，用于创建 DEFAULT */
    private ComputedStyle(boolean readonly) {
        this.readonly = readonly;
    }

    /** 复制构造，创建可写副本 */
    public ComputedStyle(ComputedStyle other) {
        this.color = other.color;
        this.backgroundColor = other.backgroundColor;
        this.borderColor = other.borderColor;
        this.width = other.width;
        this.height = other.height;
        this.padding = Arrays.copyOf(other.padding, 4);
        this.margin = Arrays.copyOf(other.margin, 4);
        this.borderWidth = other.borderWidth;
        System.arraycopy(other.borderWidths, 0, this.borderWidths, 0, 4);
        this.display = other.display;
        this.flexDirection = other.flexDirection;
        this.justifyContent = other.justifyContent;
        this.alignItems = other.alignItems;
        this.gap = other.gap;
        this.gridColumns = other.gridColumns;
        this.position = other.position;
        this.overflowX = other.overflowX;
        this.overflowY = other.overflowY;
        this.zIndex = other.zIndex;
        this.left = other.left;
        this.top = other.top;
        this.right = other.right;
        this.bottom = other.bottom;
        this.borderRadius = other.borderRadius;
        this.linearGradient = new LinearGradient(
            other.linearGradient.dir, other.linearGradient.colorStart, other.linearGradient.colorEnd);
        this.boxShadow = other.boxShadow == null ? null :
            new BoxShadow(other.boxShadow.offsetX, other.boxShadow.offsetY,
                other.boxShadow.blur, other.boxShadow.spread, other.boxShadow.color);
        this.fontSize = other.fontSize;
        this.textAlign = other.textAlign;
        this.opacity = other.opacity;
        this.lineHeight = other.lineHeight;
        this.minWidth = other.minWidth;
        this.minHeight = other.minHeight;
        this.maxWidth = other.maxWidth;
        this.maxHeight = other.maxHeight;
        this.borderBox = other.borderBox;
        this.borderTopColor = other.borderTopColor;
        this.borderRightColor = other.borderRightColor;
        this.borderBottomColor = other.borderBottomColor;
        this.borderLeftColor = other.borderLeftColor;
        this.declared.addAll(other.declared);
        this.customProperties = new java.util.HashMap<>(other.customProperties);
        this.backgroundImage = other.backgroundImage;
        this.backgroundSize = other.backgroundSize;
        this.objectFit = other.objectFit;
        this.transformTranslateX = other.transformTranslateX;
        this.transformTranslateY = other.transformTranslateY;
        this.transformScale = other.transformScale;
        this.transitionDuration = other.transitionDuration;
        this.transitionProperties = new java.util.HashSet<>(other.transitionProperties);
        this.verticalAlign = other.verticalAlign;
        this.readonly = false;
    }

    /** 检查可写性，保护 DEFAULT 实例 */
    private void checkWritable() {
        if (readonly) {
            throw new UnsupportedOperationException("DEFAULT 样式实例不可修改");
        }
    }

    // ===== Color Getter / Setter =====
    public int getColor() { return color; }
    public void setColor(int color) { checkWritable(); this.color = color; }

    public int getBackgroundColor() { return backgroundColor; }
    public void setBackgroundColor(int backgroundColor) { checkWritable(); this.backgroundColor = backgroundColor; }

    public int getBorderColor() { return borderColor; }
    public void setBorderColor(int borderColor) { checkWritable(); this.borderColor = borderColor; }

    // ===== Size =====
    public int getWidth() { return width; }
    public void setWidth(int width) { checkWritable(); this.width = width; }

    public int getHeight() { return height; }
    public void setHeight(int height) { checkWritable(); this.height = height; }

    // ===== Padding =====
    public int[] getPadding() { return Arrays.copyOf(padding, 4); }
    public int getPadding(int index) { return padding[index]; }
    public void setPadding(int[] padding) {
        checkWritable();
        if (padding == null || padding.length != 4) throw new IllegalArgumentException("padding 必须是长度为 4 的数组");
        this.padding = Arrays.copyOf(padding, 4);
    }
    public void setPadding(int top, int right, int bottom, int left) {
        checkWritable();
        this.padding[0] = top; this.padding[1] = right; this.padding[2] = bottom; this.padding[3] = left;
    }

    // ===== Margin =====
    public int[] getMargin() { return Arrays.copyOf(margin, 4); }
    public int getMargin(int index) { return margin[index]; }
    public void setMargin(int[] margin) {
        checkWritable();
        if (margin == null || margin.length != 4) throw new IllegalArgumentException("margin 必须是长度为 4 的数组");
        this.margin = Arrays.copyOf(margin, 4);
    }
    public void setMargin(int top, int right, int bottom, int left) {
        checkWritable();
        this.margin[0] = top; this.margin[1] = right; this.margin[2] = bottom; this.margin[3] = left;
    }

    // ===== Border =====
    public int getBorderWidth() { return borderWidth; }
    public void setBorderWidth(int borderWidth) { checkWritable(); this.borderWidth = Math.max(0, borderWidth); }

    /** 单边边框宽度：显式设置优先，否则沿用统一 borderWidth。 */
    public int getBorderTopWidth() { return borderWidths[0] >= 0 ? borderWidths[0] : borderWidth; }
    public int getBorderRightWidth() { return borderWidths[1] >= 0 ? borderWidths[1] : borderWidth; }
    public int getBorderBottomWidth() { return borderWidths[2] >= 0 ? borderWidths[2] : borderWidth; }
    public int getBorderLeftWidth() { return borderWidths[3] >= 0 ? borderWidths[3] : borderWidth; }

    public void setBorderTopWidth(int v) { checkWritable(); borderWidths[0] = Math.max(0, v); }
    public void setBorderRightWidth(int v) { checkWritable(); borderWidths[1] = Math.max(0, v); }
    public void setBorderBottomWidth(int v) { checkWritable(); borderWidths[2] = Math.max(0, v); }
    public void setBorderLeftWidth(int v) { checkWritable(); borderWidths[3] = Math.max(0, v); }

    /** 水平方向边框总宽（左+右）。 */
    public int getHorizontalBorder() { return getBorderLeftWidth() + getBorderRightWidth(); }
    /** 垂直方向边框总宽（上+下）。 */
    public int getVerticalBorder() { return getBorderTopWidth() + getBorderBottomWidth(); }

    // ===== 1.2：单边 padding/margin 写入 =====
    public void setPaddingTop(int v) { checkWritable(); padding[0] = v; }
    public void setPaddingRight(int v) { checkWritable(); padding[1] = v; }
    public void setPaddingBottom(int v) { checkWritable(); padding[2] = v; }
    public void setPaddingLeft(int v) { checkWritable(); padding[3] = v; }

    public void setMarginTop(int v) { checkWritable(); margin[0] = v; }
    public void setMarginRight(int v) { checkWritable(); margin[1] = v; }
    public void setMarginBottom(int v) { checkWritable(); margin[2] = v; }
    public void setMarginLeft(int v) { checkWritable(); margin[3] = v; }

    // ===== Display / Layout =====
    public DisplayType getDisplay() { return display; }
    public void setDisplay(DisplayType display) { checkWritable(); this.display = display == null ? DisplayType.BLOCK : display; }

    public FlexDirection getFlexDirection() { return flexDirection; }
    public void setFlexDirection(FlexDirection flexDirection) { checkWritable(); this.flexDirection = flexDirection == null ? FlexDirection.ROW : flexDirection; }

    public JustifyContent getJustifyContent() { return justifyContent; }
    public void setJustifyContent(JustifyContent justifyContent) { checkWritable(); this.justifyContent = justifyContent == null ? JustifyContent.FLEX_START : justifyContent; }

    public AlignItems getAlignItems() { return alignItems; }
    public void setAlignItems(AlignItems alignItems) { checkWritable(); this.alignItems = alignItems == null ? AlignItems.FLEX_START : alignItems; }

    public int getGap() { return gap; }
    public void setGap(int gap) { checkWritable(); this.gap = gap; }

    public int getGridColumns() { return gridColumns; }
    public void setGridColumns(int gridColumns) { checkWritable(); this.gridColumns = Math.max(0, gridColumns); }

    // ===== Position / Overflow =====
    public PositionType getPosition() { return position; }
    public void setPosition(PositionType p) { checkWritable(); this.position = p == null ? PositionType.STATIC : p; }

    public Overflow getOverflowX() { return overflowX; }
    public void setOverflowX(Overflow o) { checkWritable(); this.overflowX = o == null ? Overflow.VISIBLE : o; }

    /** 同时设置水平与垂直溢出行为。 */
    public void setOverflow(Overflow o) { setOverflowX(o); setOverflowY(o); }

    public Overflow getOverflowY() { return overflowY; }
    public void setOverflowY(Overflow o) { checkWritable(); this.overflowY = o == null ? Overflow.VISIBLE : o; }

    public int getZIndex() { return zIndex; }
    public void setZIndex(int z) { checkWritable(); this.zIndex = z; }

    public int getLeft() { return left; }
    public void setLeft(int v) { checkWritable(); this.left = v; }

    public int getTop() { return top; }
    public void setTop(int v) { checkWritable(); this.top = v; }

    public int getRight() { return right; }
    public void setRight(int v) { checkWritable(); this.right = v; }

    public int getBottom() { return bottom; }
    public void setBottom(int v) { checkWritable(); this.bottom = v; }

    // ===== Visual =====
    public int getBorderRadius() { return borderRadius; }
    public void setBorderRadius(int r) { checkWritable(); this.borderRadius = Math.max(0, r); }

    public LinearGradient getLinearGradient() { return linearGradient; }
    public void setLinearGradient(LinearGradient g) { checkWritable(); this.linearGradient = g == null ? new LinearGradient() : g; }

    public BoxShadow getBoxShadow() { return boxShadow; }
    public void setBoxShadow(BoxShadow s) { checkWritable(); this.boxShadow = s; }

    // ===== Text =====
    public int getFontSize() { return fontSize; }
    public void setFontSize(int fontSize) { checkWritable(); this.fontSize = fontSize; }

    public TextAlign getTextAlign() { return textAlign; }
    public void setTextAlign(TextAlign textAlign) { checkWritable(); this.textAlign = textAlign == null ? TextAlign.LEFT : textAlign; }

    // ===== Opacity =====
    public float getOpacity() { return opacity; }
    public void setOpacity(float opacity) { checkWritable(); this.opacity = Math.max(0.0f, Math.min(1.0f, opacity)); }

    // ===== 1.2：行高 / 盒尺寸约束 / 盒模型 =====
    public int getLineHeight() { return lineHeight; }
    public void setLineHeight(int lineHeight) { checkWritable(); this.lineHeight = lineHeight; }

    public int getMinWidth() { return minWidth; }
    public void setMinWidth(int v) { checkWritable(); this.minWidth = v; }

    public int getMinHeight() { return minHeight; }
    public void setMinHeight(int v) { checkWritable(); this.minHeight = v; }

    public int getMaxWidth() { return maxWidth; }
    public void setMaxWidth(int v) { checkWritable(); this.maxWidth = v; }

    public int getMaxHeight() { return maxHeight; }
    public void setMaxHeight(int v) { checkWritable(); this.maxHeight = v; }

    public boolean isBorderBox() { return borderBox; }
    public void setBorderBox(boolean v) { checkWritable(); this.borderBox = v; }

    /** 单边边框颜色：优先返回显式设置值，否则回退到统一的 borderColor。 */
    public int getBorderTopColor() { return borderTopColor != Integer.MIN_VALUE ? borderTopColor : borderColor; }
    public void setBorderTopColor(int c) { checkWritable(); this.borderTopColor = c; }

    public int getBorderRightColor() { return borderRightColor != Integer.MIN_VALUE ? borderRightColor : borderColor; }
    public void setBorderRightColor(int c) { checkWritable(); this.borderRightColor = c; }

    public int getBorderBottomColor() { return borderBottomColor != Integer.MIN_VALUE ? borderBottomColor : borderColor; }
    public void setBorderBottomColor(int c) { checkWritable(); this.borderBottomColor = c; }

    public int getBorderLeftColor() { return borderLeftColor != Integer.MIN_VALUE ? borderLeftColor : borderColor; }
    public void setBorderLeftColor(int c) { checkWritable(); this.borderLeftColor = c; }

    /** 按 上/右/下/左 顺序返回四条边框颜色。 */
    public int[] getBorderColors() {
        return new int[] { getBorderTopColor(), getBorderRightColor(), getBorderBottomColor(), getBorderLeftColor() };
    }

    // ===== 1.2：继承追踪与 CSS 变量 =====
    /** 该属性是否被显式声明（用于继承判断）。 */
    public boolean isDeclared(String property) { return declared.contains(property); }

    /** 标记属性已被声明。 */
    public void markDeclared(String property) {
        if (!readonly && property != null) declared.add(property);
    }

    /** 只读副本形式的 CSS 变量表。 */
    public java.util.Map<String, String> getCustomProperties() {
        return java.util.Collections.unmodifiableMap(customProperties);
    }

    public void setCustomProperties(java.util.Map<String, String> vars) {
        checkWritable();
        this.customProperties = vars == null ? new java.util.HashMap<>() : new java.util.HashMap<>(vars);
    }

    // ===== 1.3：图片 / 变换 / 过渡 =====
    public String getBackgroundImage() { return backgroundImage; }
    public void setBackgroundImage(String v) { checkWritable(); this.backgroundImage = v; }

    public String getBackgroundSize() { return backgroundSize; }
    public void setBackgroundSize(String v) { checkWritable(); this.backgroundSize = v == null ? "fill" : v; }

    public String getObjectFit() { return objectFit; }
    public void setObjectFit(String v) { checkWritable(); this.objectFit = v == null ? "fill" : v; }

    /** 绘制期 X 平移（像素），不影响布局与命中坐标的语义由调用方决定。 */
    public float getTransformTranslateX() { return transformTranslateX; }
    public void setTransformTranslateX(float v) { checkWritable(); this.transformTranslateX = v; }

    public float getTransformTranslateY() { return transformTranslateY; }
    public void setTransformTranslateY(float v) { checkWritable(); this.transformTranslateY = v; }

    /** 绘制期缩放（1 = 原始）。 */
    public float getTransformScale() { return transformScale; }
    public void setTransformScale(float v) { checkWritable(); this.transformScale = v <= 0 ? 1f : v; }

    public int getTransitionDuration() { return transitionDuration; }
    public void setTransitionDuration(int ms) { checkWritable(); this.transitionDuration = Math.max(0, ms); }

    public java.util.Set<String> getTransitionProperties() {
        return java.util.Collections.unmodifiableSet(transitionProperties);
    }

    public void addTransitionProperty(String p) {
        if (!readonly && p != null) transitionProperties.add(p);
    }

    public VerticalAlign getVerticalAlign() { return verticalAlign; }
    public void setVerticalAlign(VerticalAlign v) { checkWritable(); this.verticalAlign = v == null ? VerticalAlign.BASELINE : v; }
}
