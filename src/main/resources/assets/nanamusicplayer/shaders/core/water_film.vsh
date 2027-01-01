#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec2 clipPos;
out vec4 vertexColor;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // 全屏四边形铺在窗口坐标系上；圆角遮罩使用同一组 Position.xy。
    clipPos = Position.xy;
    vertexColor = Color;
}
