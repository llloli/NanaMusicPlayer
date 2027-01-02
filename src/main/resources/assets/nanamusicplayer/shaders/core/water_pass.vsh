#version 150

// 多通道离屏渲染通用的全屏四边形顶点着色器。
// 顶点直接以 NDC 坐标提交，因此忽略 ModelViewMat/ProjMat；片元统一用 gl_FragCoord 采样。
in vec3 Position;
in vec2 UV0;
in vec4 Color;

out vec2 passUv;
out vec4 passColor;

void main() {
    gl_Position = vec4(Position.xy, 0.0, 1.0);
    passUv = UV0;
    passColor = Color;
}
