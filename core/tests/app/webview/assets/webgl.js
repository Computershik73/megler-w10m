/*
 * What a page draws with WebGL, step by step, each step's pixel read back and compared: the WebView test app evaluates this in
 * its page (Main.webgl) and logs what it answers: "ok 17 of 17 ..." or "FAILED 16 of 17 stencil:0.0.0.255(want 0.255.0.255) ...",
 * then the context's limits and extensions; "none <why>" where the page is given no WebGL.
 */
(function() {
    var c = document.createElement('canvas'), why = '', bad = [], all = 0, good = 0;
    c.width = c.height = 64;
    c.addEventListener('webglcontextcreationerror', function(e) { why = e.statusMessage; });
    /* With depth, stencil and samples, as a map's or a game's drawing buffer is asked for. */
    var g = c.getContext('webgl', { depth: true, stencil: true, antialias: true, preserveDrawingBuffer: true });
    if (!g) return 'none ' + why;

    function pixel(x, y) {
        var q = new Uint8Array(4);
        g.readPixels(x, y, 1, 1, g.RGBA, g.UNSIGNED_BYTE, q);
        return [q[0], q[1], q[2], q[3]];
    }
    function check(name, got, want, within) {
        var right = got.length === want.length && got.every(function(v, i) { return Math.abs(v - want[i]) <= (within || 0); });
        var e = g.getError();
        all++;
        if (right && !e) good++;
        else bad.push(name + ':' + got.join('.') + (right ? '' : '(want ' + want.join('.') + ')') + (e ? ' error ' + e : ''));
    }
    function program(vs, fs) {
        var p = g.createProgram(), said = '';
        [[g.VERTEX_SHADER, vs], [g.FRAGMENT_SHADER, fs]].forEach(function(k) {
            var s = g.createShader(k[0]);
            g.shaderSource(s, k[1]);
            g.compileShader(s);
            if (!g.getShaderParameter(s, g.COMPILE_STATUS)) said += g.getShaderInfoLog(s);
            g.attachShader(p, s);
        });
        g.bindAttribLocation(p, 0, 'a');
        g.bindAttribLocation(p, 1, 'b');
        g.linkProgram(p);
        if (!g.getProgramParameter(p, g.LINK_STATUS)) said += g.getProgramInfoLog(p) || 'not linked';
        p.said = said.replace(/\s+/g, ' ');
        if (!said) g.useProgram(p);
        p.at = function(n) { return g.getUniformLocation(p, n); };
        return p;
    }
    function made(name, p) {
        if (p.said) { all++; bad.push(name + ':' + p.said); }
        return !p.said;
    }
    function texture(target, filter) {
        var t = g.createTexture();
        g.bindTexture(target, t);
        g.texParameteri(target, g.TEXTURE_MIN_FILTER, filter);
        g.texParameteri(target, g.TEXTURE_MAG_FILTER, g.NEAREST);
        g.texParameteri(target, g.TEXTURE_WRAP_S, g.CLAMP_TO_EDGE);
        g.texParameteri(target, g.TEXTURE_WRAP_T, g.CLAMP_TO_EDGE);
        return t;
    }
    function rgba(w, h, pixels) { g.texImage2D(g.TEXTURE_2D, 0, g.RGBA, w, h, 0, g.RGBA, g.UNSIGNED_BYTE, pixels ? new Uint8Array(pixels) : null); }
    function buffer(target, data) {
        var b = g.createBuffer();
        g.bindBuffer(target, b);
        g.bufferData(target, data, g.STATIC_DRAW);
        return b;
    }
    function whole() {
        /* One triangle over all of the picture. */
        g.bindBuffer(g.ARRAY_BUFFER, triangle);
        g.vertexAttribPointer(0, 2, g.FLOAT, false, 0, 0);
        g.drawArrays(g.TRIANGLES, 0, 3);
    }
    function clear() {
        g.clearColor(0, 0, 0, 1);
        g.clear(g.COLOR_BUFFER_BIT | g.DEPTH_BUFFER_BIT | g.STENCIL_BUFFER_BIT);
    }

    var triangle = buffer(g.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]));
    g.enableVertexAttribArray(0);
    g.viewport(0, 0, 64, 64);

    var flat = 'attribute vec2 a; varying vec2 v; uniform float z; void main() { v = a * 0.5 + 0.5; gl_Position = vec4(a, z * 2.0 - 1.0, 1.0); }';
    var paint = program(flat, 'precision mediump float; uniform vec4 k; void main() { gl_FragColor = k; }');
    var show = program(flat, 'precision mediump float; varying vec2 v; uniform sampler2D s; uniform vec4 k; void main() { gl_FragColor = texture2D(s, v) * k; }');
    function fill(r, gr, b, a, z) { g.useProgram(paint); g.uniform4f(paint.at('k'), r, gr, b, a); g.uniform1f(paint.at('z'), z || 0); whole(); }
    if (!made('paint', paint) || !made('show', show)) return 'FAILED ' + bad.join(' ');

    /* A texture's colour, by a uniform and a varying, before something further away. */
    clear();
    g.enable(g.DEPTH_TEST);
    var plain = texture(g.TEXTURE_2D, g.NEAREST);
    rgba(1, 1, [255, 128, 64, 255]);
    g.useProgram(show);
    g.uniform4f(show.at('k'), 1, 1, 0.5, 1);
    g.uniform1f(show.at('z'), 0.25);
    whole();
    fill(0, 0, 1, 1, 0.75);
    check('texture', pixel(20, 40), [255, 128, 32, 255], 1);

    /* A cube turned a little, seen in perspective, drawn by 16-bit indices: its front face over its back. */
    var turned = program('attribute vec3 a; attribute vec3 b; uniform mat4 m; varying vec3 v; void main() { v = b; gl_Position = m * vec4(a, 1.0); }',
            'precision mediump float; varying vec3 v; void main() { gl_FragColor = vec4(v, 1.0); }');
    if (made('cube', turned)) {
        var at = [], index = [], faces = [[0, 0, 1, 1, 0, 0], [0, 0, -1, 0, 1, 0], [1, 0, 0, 0, 0, 1], [-1, 0, 0, 1, 1, 0], [0, 1, 0, 0, 1, 1], [0, -1, 0, 1, 0, 1]];
        faces.forEach(function(f, n) {
            var n3 = f.slice(0, 3), u = n3[0] ? [0, 1, 0] : [1, 0, 0], w = [n3[1] * u[2] - n3[2] * u[1], n3[2] * u[0] - n3[0] * u[2], n3[0] * u[1] - n3[1] * u[0]];
            [[-1, -1], [1, -1], [1, 1], [-1, 1]].forEach(function(k) {
                for (var i = 0; i < 3; i++) at.push(n3[i] + u[i] * k[0] + w[i] * k[1]);
                at.push(f[3], f[4], f[5]);
            });
            index.push(4 * n, 4 * n + 1, 4 * n + 2, 4 * n, 4 * n + 2, 4 * n + 3);
        });
        clear();
        g.useProgram(turned);
        var cube = buffer(g.ARRAY_BUFFER, new Float32Array(at)), list = buffer(g.ELEMENT_ARRAY_BUFFER, new Uint16Array(index));
        g.enableVertexAttribArray(1);
        g.vertexAttribPointer(0, 3, g.FLOAT, false, 24, 0);
        g.vertexAttribPointer(1, 3, g.FLOAT, false, 24, 12);
        /* Perspective (near 1, far 10), 4 away, turned by a quarter of a radian about y. */
        var s = Math.sin(0.25), o = Math.cos(0.25);
        g.uniformMatrix4fv(turned.at('m'), false, new Float32Array([2 * o, 0, s * 11 / 9, s, 0, 2, 0, 0, 2 * s, 0, -o * 11 / 9, -o, 0, 0, 4 * 11 / 9 - 20 / 9, 4]));
        g.drawElements(g.TRIANGLES, 36, g.UNSIGNED_SHORT, 0);
        check('cube', pixel(30, 32), [255, 0, 0, 255]);
        check('cube-side', pixel(1, 1), [0, 0, 0, 255]);
        g.disableVertexAttribArray(1);
    }
    g.disable(g.DEPTH_TEST);

    /* Mipmaps: a chequer of black and white, drawn far smaller than it is, is grey. */
    var chequer = [];
    for (var i = 0; i < 256 * 256; i++) { var on = ((i & 1) ^ ((i >> 8) & 1)) * 255; chequer.push(on, on, on, 255); }
    texture(g.TEXTURE_2D, g.LINEAR_MIPMAP_NEAREST);
    rgba(256, 256, chequer);
    g.generateMipmap(g.TEXTURE_2D);
    g.useProgram(show);
    g.uniform4f(show.at('k'), 1, 1, 1, 1);
    whole();
    check('mipmaps', pixel(20, 40), [128, 128, 128, 255], 2);

    /* Blending, a stencil and a scissor. */
    clear();
    fill(0, 0, 1, 1);
    g.enable(g.BLEND);
    g.blendFunc(g.SRC_ALPHA, g.ONE_MINUS_SRC_ALPHA);
    fill(1, 0, 0, 0.5);
    g.disable(g.BLEND);
    check('blend', pixel(20, 40).slice(0, 3), [128, 0, 128], 2);
    clear();
    g.enable(g.STENCIL_TEST);
    g.stencilFunc(g.ALWAYS, 1, 255);
    g.stencilOp(g.KEEP, g.KEEP, g.REPLACE);
    g.enable(g.SCISSOR_TEST);
    g.scissor(0, 0, 32, 64);
    fill(1, 0, 0, 1);
    g.disable(g.SCISSOR_TEST);
    g.stencilFunc(g.EQUAL, 1, 255);
    g.stencilOp(g.KEEP, g.KEEP, g.KEEP);
    fill(0, 1, 0, 1);
    g.disable(g.STENCIL_TEST);
    check('stencil', pixel(20, 40), [0, 255, 0, 255]);
    check('scissor', pixel(40, 40), [0, 0, 0, 255]);

    /* A cube map: a colour for each side, that of the direction (0, 0, -1). */
    var sky = program(flat, 'precision mediump float; varying vec2 v; uniform samplerCube s; void main() { gl_FragColor = textureCube(s, vec3(v - 0.5, -1.0)); }');
    if (made('cube-map', sky)) {
        texture(g.TEXTURE_CUBE_MAP, g.NEAREST);
        for (i = 0; i < 6; i++) g.texImage2D(g.TEXTURE_CUBE_MAP_POSITIVE_X + i, 0, g.RGBA, 1, 1, 0, g.RGBA, g.UNSIGNED_BYTE, new Uint8Array([40 * i, 255 - 40 * i, 7, 255]));
        whole();
        check('cube-map', pixel(20, 40), [200, 55, 7, 255], 1);
    }

    /* A point of 16 pixels, its colour by gl_PointCoord: said, not a step (at Direct3D's level 9_3 ANGLE draws none wider than a pixel). */
    var said = [], point = program('attribute vec2 a; void main() { gl_Position = vec4(a, 0.0, 1.0); gl_PointSize = 16.0; }',
            'precision mediump float; void main() { gl_FragColor = vec4(gl_PointCoord.x > 0.5 ? 1.0 : 0.0, 1.0, 0.0, 1.0); }');
    if (made('points', point)) {
        clear();
        buffer(g.ARRAY_BUFFER, new Float32Array([0, 0]));
        g.vertexAttribPointer(0, 2, g.FLOAT, false, 0, 0);
        g.drawArrays(g.POINTS, 0, 1);
        var dots = pixel(35, 32).concat(pixel(28, 32)).concat(pixel(45, 32)).join('.');
        said.push('points=' + (dots === '255.255.0.255.0.255.0.255.0.0.0.255' ? 'drawn' : dots), 'point-size=' + g.getParameter(g.ALIASED_POINT_SIZE_RANGE)[1]);
        g.getError();
    }

    /* A loop, a branch, gl_FragCoord and an array of uniforms. */
    var worked = program('attribute vec2 a; uniform vec4 bones[8]; varying vec4 v; void main() { v = bones[int(a.x > 2.0 ? 5.0 : 5.0)]; gl_Position = vec4(a, 0.0, 1.0); }',
            'precision mediump float; varying vec4 v; uniform vec4 lights[4]; void main() { vec4 t = vec4(0.0); for (int i = 0; i < 4; i++) t += lights[i]; '
            + 'if (gl_FragCoord.x < 32.0) t = v; gl_FragColor = vec4(t.rgb, 1.0); }');
    if (made('shader', worked)) {
        var bones = new Float32Array(32), lights = new Float32Array(16);
        bones.set([0.2, 0.4, 0.6, 1], 20);
        for (i = 0; i < 4; i++) lights.set([0.25, 0.125, 0, 0], 4 * i);
        g.uniform4fv(worked.at('bones'), bones);
        g.uniform4fv(worked.at('lights'), lights);
        whole();
        check('shader', pixel(20, 40).concat(pixel(40, 40)), [51, 102, 153, 255, 255, 128, 0, 255], 1);
    }

    /* A picture drawn into a texture, with a depth of its own, and that texture drawn. */
    var into = g.createFramebuffer(), colour = texture(g.TEXTURE_2D, g.NEAREST), deep = g.createRenderbuffer();
    rgba(64, 64, null);
    g.bindFramebuffer(g.FRAMEBUFFER, into);
    g.framebufferTexture2D(g.FRAMEBUFFER, g.COLOR_ATTACHMENT0, g.TEXTURE_2D, colour, 0);
    g.bindRenderbuffer(g.RENDERBUFFER, deep);
    g.renderbufferStorage(g.RENDERBUFFER, g.DEPTH_COMPONENT16, 64, 64);
    g.framebufferRenderbuffer(g.FRAMEBUFFER, g.DEPTH_ATTACHMENT, g.RENDERBUFFER, deep);
    g.bindTexture(g.TEXTURE_2D, null);
    g.enable(g.DEPTH_TEST);
    clear();
    fill(0.2, 0.4, 0.6, 1, 0.25);
    fill(1, 1, 1, 1, 0.5);
    g.disable(g.DEPTH_TEST);
    check('into-texture', g.checkFramebufferStatus(g.FRAMEBUFFER) === g.FRAMEBUFFER_COMPLETE ? pixel(20, 40) : ['incomplete'], [51, 102, 153, 255], 1);
    g.bindFramebuffer(g.FRAMEBUFFER, null);
    g.bindTexture(g.TEXTURE_2D, colour);
    clear();
    g.useProgram(show);
    g.uniform4f(show.at('k'), 1, 1, 1, 1);
    whole();
    check('from-texture', pixel(20, 40), [51, 102, 153, 255], 1);

    /* A canvas's picture as a texture, and a part of it changed. */
    var two = document.createElement('canvas'), x = two.getContext('2d');
    two.width = two.height = 16;
    x.fillStyle = 'rgb(200,30,90)';
    x.fillRect(0, 0, 16, 16);
    texture(g.TEXTURE_2D, g.NEAREST);
    g.texImage2D(g.TEXTURE_2D, 0, g.RGBA, g.RGBA, g.UNSIGNED_BYTE, two);
    g.texSubImage2D(g.TEXTURE_2D, 0, 8, 0, 8, 16, g.RGBA, g.UNSIGNED_BYTE, new Uint8Array(8 * 16 * 4).fill(255));
    whole();
    check('canvas', pixel(20, 40).concat(pixel(40, 40)), [200, 30, 90, 255, 255, 255, 255, 255], 1);

    /* The extensions a page counts on most, where they are offered. */
    if (g.getExtension('OES_standard_derivatives')) {
        var slope = program(flat, '#extension GL_OES_standard_derivatives : enable\nprecision highp float; varying vec2 v; void main() { gl_FragColor = vec4(dFdx(v.x) * 32.0, fwidth(v.y) * 64.0, 0.0, 1.0); }');
        if (made('derivatives', slope)) {
            whole();
            check('derivatives', pixel(20, 40), [128, 255, 0, 255], 2);
        }
    }
    if (g.getExtension('OES_texture_float')) {
        texture(g.TEXTURE_2D, g.NEAREST);
        g.texImage2D(g.TEXTURE_2D, 0, g.RGBA, 1, 1, 0, g.RGBA, g.FLOAT, new Float32Array([2, 0.5, 100, 1]));
        g.useProgram(show);
        g.uniform4f(show.at('k'), 0.25, 1, 0.001, 1);
        whole();
        check('float-texture', pixel(20, 40), [128, 128, 26, 255], 1);
    }
    var kept = g.getExtension('OES_vertex_array_object');
    if (kept) {
        var own = kept.createVertexArrayOES();
        kept.bindVertexArrayOES(own);
        g.enableVertexAttribArray(0);
        g.bindBuffer(g.ARRAY_BUFFER, triangle);
        g.vertexAttribPointer(0, 2, g.FLOAT, false, 0, 0);
        kept.bindVertexArrayOES(null);
        g.disableVertexAttribArray(0);
        g.useProgram(paint);
        g.uniform4f(paint.at('k'), 0, 1, 1, 1);
        kept.bindVertexArrayOES(own);
        g.drawArrays(g.TRIANGLES, 0, 3);
        kept.bindVertexArrayOES(null);
        g.enableVertexAttribArray(0);
        check('vertex-arrays', pixel(20, 40), [0, 255, 255, 255]);
    }
    var many = g.getExtension('ANGLE_instanced_arrays');
    if (many) {
        var placed = program('attribute vec2 a; attribute float b; void main() { gl_Position = vec4(a * 0.25 + vec2(b, 0.0), 0.0, 1.0); }', 'precision mediump float; void main() { gl_FragColor = vec4(1.0); }');
        if (made('instances', placed)) {
            clear();
            buffer(g.ARRAY_BUFFER, new Float32Array([-0.5, 0.5]));
            g.enableVertexAttribArray(1);
            g.vertexAttribPointer(1, 1, g.FLOAT, false, 0, 0);
            many.vertexAttribDivisorANGLE(1, 1);
            g.bindBuffer(g.ARRAY_BUFFER, triangle);
            g.vertexAttribPointer(0, 2, g.FLOAT, false, 0, 0);
            many.drawArraysInstancedANGLE(g.TRIANGLES, 0, 3, 2);
            many.vertexAttribDivisorANGLE(1, 0);
            g.disableVertexAttribArray(1);
            check('instances', [pixel(16, 32)[0], pixel(48, 32)[0], pixel(4, 32)[0]], [255, 255, 0]);
        }
    }
    /* Depth textures: a quarter of the depth, drawn as a colour. */
    if (g.getExtension('WEBGL_depth_texture'))
        [[g.DEPTH_COMPONENT, g.UNSIGNED_SHORT, g.DEPTH_ATTACHMENT, '16'], [g.DEPTH_COMPONENT, g.UNSIGNED_INT, g.DEPTH_ATTACHMENT, '32'],
         [g.DEPTH_STENCIL, 0x84FA, g.DEPTH_STENCIL_ATTACHMENT, '24-8']].forEach(function(k) {
            var f = g.createFramebuffer(), depth, status;
            colour = texture(g.TEXTURE_2D, g.NEAREST);
            rgba(64, 64, null);
            depth = texture(g.TEXTURE_2D, g.NEAREST);
            g.texImage2D(g.TEXTURE_2D, 0, k[0], 64, 64, 0, k[0], k[1], null);
            g.bindTexture(g.TEXTURE_2D, null);
            g.bindFramebuffer(g.FRAMEBUFFER, f);
            g.framebufferTexture2D(g.FRAMEBUFFER, g.COLOR_ATTACHMENT0, g.TEXTURE_2D, colour, 0);
            g.framebufferTexture2D(g.FRAMEBUFFER, k[2], g.TEXTURE_2D, depth, 0);
            status = g.checkFramebufferStatus(g.FRAMEBUFFER);
            g.enable(g.DEPTH_TEST);
            clear();
            fill(0.2, 0.4, 0.6, 1, 0.25);
            fill(1, 1, 1, 1, 0.5);
            g.disable(g.DEPTH_TEST);
            check('with-depth-' + k[3], status === g.FRAMEBUFFER_COMPLETE ? pixel(20, 40) : ['incomplete'], [51, 102, 153, 255], 1);
            g.bindFramebuffer(g.FRAMEBUFFER, null);
            g.bindTexture(g.TEXTURE_2D, depth);
            clear();
            g.useProgram(show);
            g.uniform4f(show.at('k'), 1, 1, 1, 1);
            whole();
            check('depth-' + k[3], [pixel(20, 40)[0]], [64], 1);
            g.bindTexture(g.TEXTURE_2D, null);
        });

    /* As many varyings as OpenGL ES 2 promises: said, not a step (Direct3D's level 9_3 has room for one less). */
    var vs = 'attribute vec2 a;', fs = 'precision mediump float;', set = '', sum = 'vec4(0.0)';
    for (i = 0; i < 8; i++) { vs += ' varying vec4 v' + i + ';'; fs += ' varying vec4 v' + i + ';'; set += ' v' + i + ' = vec4(a * 0.0 + 0.125, 0.0, 1.0);'; sum += ' + v' + i; }
    var most = program(vs + ' void main() {' + set + ' gl_Position = vec4(a, 0.0, 1.0); }', fs + ' void main() { gl_FragColor = ' + sum + '; }');
    if (!most.said) whole();
    said.push('8-varyings=' + (most.said ? 'refused' : pixel(20, 40).join('.')));
    g.getError();

    said.push('varyings=' + g.getParameter(g.MAX_VARYING_VECTORS), 'texture=' + g.getParameter(g.MAX_TEXTURE_SIZE), 'samples=' + g.getParameter(g.SAMPLES),
            'depth=' + g.getParameter(g.DEPTH_BITS), 'stencil=' + g.getParameter(g.STENCIL_BITS),
            // (Apart from the list, which is longer than a line of the log.)
            'depth-textures=' + (g.getExtension('WEBGL_depth_texture') != null), 'extensions=' + g.getSupportedExtensions().join(','));
    return (bad.length ? 'FAILED ' : 'ok ') + good + ' of ' + all + ' ' + bad.concat(said).join(' ');
})()
