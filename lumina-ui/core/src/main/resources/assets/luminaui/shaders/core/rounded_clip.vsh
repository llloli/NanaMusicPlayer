#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec2 ViewSize;
uniform vec2 ShapeCenter;

out vec2 localPos;
out vec2 screenUv;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // UV0 由 CPU 直接给出，是画布坐标下相对形状中心的局部坐标；
    // 不用 Position，因为它可能已经被 PoseStack 变换过。
    localPos = UV0;
    vec2 canvasPos = UV0 + ShapeCenter;
    // 裁剪前快照（GL 纹理原点在左下角）对应的屏幕 UV。
    screenUv = vec2(canvasPos.x / ViewSize.x, 1.0 - canvasPos.y / ViewSize.y);
}
