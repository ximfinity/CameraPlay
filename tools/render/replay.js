// Renders game frames recorded by the JVM tests (RecordingGl) in headless Chromium's WebGL2,
// with the real shaders: GLSL ES 3.00 is the same dialect as OpenGL ES 3.0 on the phone.
// Usage: node tools/render/replay.js <dir with *.json logs> <output dir for PNGs>
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const inDir = process.argv[2];
const outDir = process.argv[3];
fs.mkdirSync(outDir, { recursive: true });

(async () => {
  const browser = await chromium.launch({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
  let failed = false;
  for (const file of fs.readdirSync(inDir).filter(f => f.endsWith('.json')).sort()) {
    const log = JSON.parse(fs.readFileSync(path.join(inDir, file), 'utf8'));
    const page = await browser.newPage({ viewport: { width: log.width, height: log.height } });
    page.on('console', m => console.log(`[${file}]`, m.text()));
    await page.setContent(`<canvas id=c width=${log.width} height=${log.height}></canvas>`);
    const result = await page.evaluate((log) => {
      const c = document.getElementById('c');
      const gl = c.getContext('webgl2', { preserveDrawingBuffer: true, antialias: false, premultipliedAlpha: false });
      if (!gl) return { errors: ['no webgl2'] };
      const obj = new Map();
      const errors = [];
      const shots = {};
      const shaderNames = new Map();
      const T = (id) => (id === 0 ? null : obj.get(id));
      gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
      for (const [op, ...a] of log.ops) {
        switch (op) {
          case 'frame': break;
          case 'capture': shots[a[0]] = c.toDataURL('image/png'); break;
          case 'enable': gl.enable(a[0]); break;
          case 'disable': gl.disable(a[0]); break;
          case 'blendFunc': gl.blendFunc(a[0], a[1]); break;
          case 'blendEquation': gl.blendEquation(a[0]); break;
          case 'clearColor': gl.clearColor(a[0], a[1], a[2], a[3]); break;
          case 'clear': gl.clear(a[0]); break;
          case 'viewport': gl.viewport(a[0], a[1], a[2], a[3]); break;
          case 'createShader': obj.set(a[0], gl.createShader(a[1])); break;
          case 'shaderSource': {
            const first = a[1].split('\n').find(l => /^\s*\/\/\s*\S/.test(l)) || '';
            shaderNames.set(a[0], first.trim().slice(0, 60));
            gl.shaderSource(obj.get(a[0]), a[1]); break;
          }
          case 'compileShader': {
            const s = obj.get(a[0]);
            gl.compileShader(s);
            if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) errors.push('compile ' + shaderNames.get(a[0]) + ': ' + gl.getShaderInfoLog(s));
            break;
          }
          case 'createProgram': obj.set(a[0], gl.createProgram()); break;
          case 'attachShader': gl.attachShader(obj.get(a[0]), obj.get(a[1])); break;
          case 'linkProgram': {
            const p = obj.get(a[0]);
            gl.linkProgram(p);
            if (!gl.getProgramParameter(p, gl.LINK_STATUS)) errors.push('link: ' + gl.getProgramInfoLog(p));
            break;
          }
          case 'useProgram': gl.useProgram(T(a[0])); break;
          case 'getUniformLocation': obj.set(a[0], gl.getUniformLocation(obj.get(a[1]), a[2])); break;
          case 'uniform1f': gl.uniform1f(obj.get(a[0]), a[1]); break;
          case 'uniform2f': gl.uniform2f(obj.get(a[0]), a[1], a[2]); break;
          case 'uniform3f': gl.uniform3f(obj.get(a[0]), a[1], a[2], a[3]); break;
          case 'uniform4f': gl.uniform4f(obj.get(a[0]), a[1], a[2], a[3], a[4]); break;
          case 'uniform1i': gl.uniform1i(obj.get(a[0]), a[1]); break;
          case 'uniform4fv': gl.uniform4fv(obj.get(a[0]), new Float32Array(a[1])); break;
          case 'uniformMatrix3fv': gl.uniformMatrix3fv(obj.get(a[0]), false, new Float32Array(a[1])); break;
          case 'createBuffer': obj.set(a[0], gl.createBuffer()); break;
          case 'bindBuffer': gl.bindBuffer(a[0], T(a[1])); break;
          case 'bufferData': gl.bufferData(a[0], a[1], a[2]); break;
          case 'bufferSubData': gl.bufferSubData(a[0], a[1], new Float32Array(a[2])); break;
          case 'createVertexArray': obj.set(a[0], gl.createVertexArray()); break;
          case 'bindVertexArray': gl.bindVertexArray(T(a[0])); break;
          case 'enableVertexAttribArray': gl.enableVertexAttribArray(a[0]); break;
          case 'vertexAttribPointer': gl.vertexAttribPointer(a[0], a[1], a[2], a[3], a[4], a[5]); break;
          case 'vertexAttribDivisor': gl.vertexAttribDivisor(a[0], a[1]); break;
          case 'drawArrays': gl.drawArrays(a[0], a[1], a[2]); break;
          case 'drawArraysInstanced': gl.drawArraysInstanced(a[0], a[1], a[2], a[3]); break;
          case 'createTexture': obj.set(a[0], gl.createTexture()); break;
          case 'deleteTexture': gl.deleteTexture(obj.get(a[0])); break;
          case 'bindTexture': gl.bindTexture(a[0], T(a[1])); break;
          case 'activeTexture': gl.activeTexture(a[0]); break;
          case 'texParameteri': gl.texParameteri(a[0], a[1], a[2]); break;
          case 'texImage2D': gl.texImage2D(a[0], a[1], a[2], a[3], a[4], 0, a[5], a[6], null); break;
          case 'texImage2DRgba': {
            const bin = atob(a[2]);
            const px = new Uint8Array(bin.length);
            for (let i = 0; i < bin.length; i++) px[i] = bin.charCodeAt(i);
            gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
            gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, a[0], a[1], 0, gl.RGBA, gl.UNSIGNED_BYTE, px);
            gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
            break;
          }
          case 'uploadImage': {
            // Premultiplied RGBA art, logged by RecordingGl.uploadImage.
            const bin = atob(a[2]);
            const px = new Uint8Array(bin.length);
            for (let i = 0; i < bin.length; i++) px[i] = bin.charCodeAt(i);
            gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false);
            gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, a[0], a[1], 0, gl.RGBA, gl.UNSIGNED_BYTE, px);
            gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, true);
            break;
          }
          case 'generateMipmap': gl.generateMipmap(a[0]); break;
          case 'createFramebuffer': obj.set(a[0], gl.createFramebuffer()); break;
          case 'deleteFramebuffer': gl.deleteFramebuffer(obj.get(a[0])); break;
          case 'bindFramebuffer': gl.bindFramebuffer(a[0], T(a[1])); break;
          case 'framebufferTexture2D': gl.framebufferTexture2D(a[0], a[1], a[2], obj.get(a[3]), a[4]); break;
          case 'uploadText': {
            // Same look as AndroidGlBackend.uploadText: bold white 96 px, soft black shadow, 128 px tall.
            const [text, w] = a;
            const cv = document.createElement('canvas');
            cv.width = w; cv.height = 128;
            const ctx = cv.getContext('2d');
            ctx.font = 'bold 96px sans-serif';
            const natural = ctx.measureText(text).width + 32;
            if (natural > w) { ctx.translate(16, 0); ctx.scale((w - 32) / (natural - 32), 1); ctx.translate(-16, 0); }
            ctx.shadowColor = 'black'; ctx.shadowBlur = 10;
            ctx.fillStyle = 'white';
            ctx.fillText(text, 16, 98);
            gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, cv);
            break;
          }
          default: errors.push('unknown op ' + op);
        }
      }
      const e = gl.getError();
      if (e) errors.push('gl error ' + e);
      return { errors, shots };
    }, log);
    for (const err of result.errors) { console.error(`${file}: ${err}`); failed = true; }
    for (const [name, url] of Object.entries(result.shots)) {
      const out = path.join(outDir, name + '.png');
      fs.writeFileSync(out, Buffer.from(url.split(',')[1], 'base64'));
      console.log('wrote', out);
    }
    await page.close();
  }
  await browser.close();
  process.exit(failed ? 1 : 0);
})();
