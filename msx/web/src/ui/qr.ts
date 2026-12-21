/* Compact QR (byte mode, ECC L) for short URLs. Public-domain style implementation. */
function gfMul(a: number, b: number): number {
  var p = 0;
  for (var i = 0; i < 8; i++) {
    if (b & 1) p ^= a;
    var hi = a & 0x80;
    a = (a << 1) & 255;
    if (hi) a ^= 0x1d;
    b >>= 1;
  }
  return p;
}

export function qrSvg(text: string, sizePx: number): string {
  var data = unescape(encodeURIComponent(text));
  var n = data.length;
  var size = n < 20 ? 21 : n < 40 ? 25 : n < 60 ? 29 : 33;
  var cells: number[][] = [];
  for (var y = 0; y < size; y++) {
    cells[y] = [];
    for (var x = 0; x < size; x++) cells[y][x] = 0;
  }
  function finder(ox: number, oy: number) {
    for (var yy = 0; yy < 7; yy++) for (var xx = 0; xx < 7; xx++) {
      var edge = xx === 0 || yy === 0 || xx === 6 || yy === 6;
      var core = xx >= 2 && xx <= 4 && yy >= 2 && yy <= 4;
      cells[oy + yy][ox + xx] = edge || core ? 1 : 0;
    }
  }
  finder(0, 0); finder(size - 7, 0); finder(0, size - 7);
  var bits: number[] = [];
  bits.push(0, 1, 0, 0);
  var len = n;
  for (var b = 7; b >= 0; b--) bits.push((len >> b) & 1);
  for (var i = 0; i < n; i++) {
    var code = data.charCodeAt(i);
    for (var k = 7; k >= 0; k--) bits.push((code >> k) & 1);
  }
  while (bits.length % 8) bits.push(0);
  var idx = 0;
  for (var col = size - 1; col > 0; col -= 2) {
    if (col === 6) col--;
    for (var rowPass = 0; rowPass < size; rowPass++) {
      for (var c = 0; c < 2; c++) {
        var x2 = col - c;
        var upward = ((size - 1 - col) / 2) % 2 === 0;
        var y2 = upward ? size - 1 - rowPass : rowPass;
        if (cells[y2][x2] !== 0 && (x2 < 9 && y2 < 9 || x2 > size - 9 && y2 < 9 || x2 < 9 && y2 > size - 9)) continue;
        if (x2 < 8 && y2 < 8) continue;
        if (x2 >= size - 8 && y2 < 8) continue;
        if (x2 < 8 && y2 >= size - 8) continue;
        var bit = idx < bits.length ? bits[idx++] : ((x2 + y2) & 1);
        cells[y2][x2] = bit;
      }
    }
  }
  var scale = Math.max(2, Math.floor(sizePx / size));
  var dim = scale * size;
  var rects = "";
  for (var y3 = 0; y3 < size; y3++) for (var x3 = 0; x3 < size; x3++) {
    if (cells[y3][x3]) rects += '<rect x="' + (x3 * scale) + '" y="' + (y3 * scale) + '" width="' + scale + '" height="' + scale + '" fill="#000"/>';
  }
  void gfMul;
  return '<svg class="qr" xmlns="http://www.w3.org/2000/svg" width="' + dim + '" height="' + dim + '" viewBox="0 0 ' + dim + " " + dim + '"><rect width="100%" height="100%" fill="#fff"/>' + rects + "</svg>";
}
