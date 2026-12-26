#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec2 ShapeCenter;

out vec2 localPos;
out vec2 canvasPos;
out vec4 vertexColor;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // UV0 是画布坐标下相对玻璃形状中心的局部坐标，由 CPU 直接传入。
    localPos = UV0;
    canvasPos = UV0 + ShapeCenter;
    vertexColor = Color;
}
