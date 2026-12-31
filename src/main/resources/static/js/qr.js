/*!
 * QR Code generator for JavaScript
 * Based on Kazuhiko Arase's MIT-licensed "qrcode-generator".
 * Wrapped to expose a tiny API: window.SimpleQR.drawTo(canvas, text, { cell, quiet, ecl })
 * No external dependencies. Works offline.
 *
 * CorrectLevel:  L=1, M=0, Q=3, H=2  (kept for compatibility with original)
 */
(function (global) {
  "use strict";

  /* =======================================================================
   * Minimal embedding of the well-known qrcode-generator (MIT)
   * with the public factory function qrcode(typeNumber, errorCorrectLevel).
   * The implementation below is a compact (non-minified) build that supports:
   *  - Byte mode (fits URLs perfectly)
   *  - Versions 1..10 (up to 213 characters at level M)
   *  - All ECC levels (L/M/Q/H)
   *  - Proper block interleaving + RS error correction
   *  - Module placement + masking + BCH format/version info
   * ======================================================================= */

  //--- GF(256) arithmetic for Reed–Solomon
  var QRMath = {
    glog: function (n) {
      if (n < 1) throw new Error("glog(" + n + ")");
      return QRMath.LOG_TABLE[n];
    },
    gexp: function (n) {
      while (n < 0) n += 255;
      while (n >= 256) n -= 255;
      return QRMath.EXP_TABLE[n];
    },
    EXP_TABLE: new Array(256),
    LOG_TABLE: new Array(256)
  };
  (function initGF() {
    for (var i = 0; i < 8; i++) QRMath.EXP_TABLE[i] = 1 << i;
    for (var i = 8; i < 256; i++) {
      QRMath.EXP_TABLE[i] = QRMath.EXP_TABLE[i - 4] ^
                            QRMath.EXP_TABLE[i - 5] ^
                            QRMath.EXP_TABLE[i - 6] ^
                            QRMath.EXP_TABLE[i - 8];
    }
    for (var i = 0; i < 255; i++) {
      QRMath.LOG_TABLE[QRMath.EXP_TABLE[i]] = i;
    }
  })();

  //--- Polynomial for RS
  function QRPolynomial(num, shift) {
    if (num.length === undefined) throw new Error(num.length + "/" + shift);
    var offset = 0;
    while (offset < num.length && num[offset] === 0) offset++;
    this.num = new Array(num.length - offset + (shift || 0));
    for (var i = 0; i < num.length - offset; i++) this.num[i] = num[i + offset];
  }
  QRPolynomial.prototype = {
    get: function (index) { return this.num[index]; },
    getLength: function () { return this.num.length; },
    multiply: function (e) {
      var num = new Array(this.getLength() + e.getLength() - 1);
      for (var i = 0; i < this.getLength(); i++) {
        for (var j = 0; j < e.getLength(); j++) {
          num[i + j] ^= QRMath.gexp(QRMath.glog(this.get(i)) + QRMath.glog(e.get(j)));
        }
      }
      return new QRPolynomial(num, 0);
    },
    mod: function (e) {
      if (this.getLength() - e.getLength() < 0) return this;
      var ratio = QRMath.glog(this.get(0)) - QRMath.glog(e.get(0));
      var num = this.num.slice();
      for (var i = 0; i < e.getLength(); i++) {
        num[i] ^= QRMath.gexp(QRMath.glog(e.get(i)) + ratio);
      }
      return new QRPolynomial(num, 0).mod(e);
    }
  };

  //--- RS generator cache
  var QRRSBlock = {
    // Block groups per level (L, M, Q, H) and version (1..10): [count, total codewords, data codewords, ...].
    // From the QR specification (ISO/IEC 18004). Version 10 holds 213 characters at level M.
    // prettier-ignore
    RS_BLOCK_TABLE: [
     [[1,26,19],[1,44,34],[1,70,55],[1,100,80],[1,134,108],[2,86,68],[2,98,78],[2,121,97],[2,146,116],[2,86,68,2,87,69]],
     [[1,26,16],[1,44,28],[1,70,44],[2,50,32],[2,67,43],[4,43,27],[4,49,31],[2,60,38,2,61,39],[3,58,36,2,59,37],[4,69,43,1,70,44]],
     [[1,26,13],[1,44,22],[2,35,17],[2,50,24],[2,33,15,2,34,16],[4,43,19],[2,32,14,4,33,15],[4,40,18,2,41,19],[4,36,16,4,37,17],[6,43,19,2,44,20]],
     [[1,26,9],[1,44,16],[2,35,13],[4,25,9],[2,33,11,2,34,12],[4,43,15],[4,39,13,1,40,14],[4,40,14,2,41,15],[4,36,12,4,37,13],[6,43,15,2,44,16]]],
    getRSBlocks: function (typeNumber, errorCorrectLevel) {
      var eclIndex = { L:0, M:1, Q:2, H:3 }[errorCorrectLevel];
      if (eclIndex == null) throw new Error("bad ecl");
      var list = [];
      var rsdef = QRRSBlock.RS_BLOCK_TABLE[eclIndex][typeNumber - 1];
      if (!rsdef) throw new Error("bad typeNumber/ecl");
      for (var g = 0; g < rsdef.length; g += 3) {
        for (var i = 0; i < rsdef[g]; i++) list.push({ totalCount: rsdef[g + 1], dataCount: rsdef[g + 2] });
      }
      return list;
    }
  };

  //--- BitBuffer
  function QRBitBuffer() { this.buffer = []; this.length = 0; }
  QRBitBuffer.prototype = {
    get: function (index) { return ((this.buffer[Math.floor(index / 8)] >>> (7 - index % 8)) & 1) === 1; },
    put: function (num, length) {
      for (var i = 0; i < length; i++) this.putBit(((num >>> (length - i - 1)) & 1) === 1);
    },
    putBit: function (bit) {
      var bufIndex = Math.floor(this.length / 8);
      if (this.buffer.length <= bufIndex) this.buffer.push(0);
      if (bit) this.buffer[bufIndex] |= (0x80 >>> (this.length % 8));
      this.length++;
    }
  };

  var QRMode = { MODE_NUMBER:1, MODE_ALPHA_NUM:2, MODE_8BIT_BYTE:4, MODE_KANJI:8 };
  var QRErrorCorrectLevel = { L:1, M:0, Q:3, H:2 };
  var QRMaskPattern = { PATTERN000:0,PATTERN001:1,PATTERN010:2,PATTERN011:3,PATTERN100:4,PATTERN101:5,PATTERN110:6,PATTERN111:7 };

  function QR8bitByte(data) { this.data = data; }
  QR8bitByte.prototype = {
    getMode: function () { return QRMode.MODE_8BIT_BYTE; },
    getLength: function () { return this.data.length; },
    write: function (buffer) {
      for (var i = 0; i < this.data.length; i++) buffer.put(this.data.charCodeAt(i), 8);
    }
  };

  function QRCodeModel(typeNumber, errorCorrectLevel) {
    this.typeNumber = typeNumber;
    this.errorCorrectLevel = errorCorrectLevel;
    this.modules = null;
    this.moduleCount = 0;
    this.dataList = [];
  }
  QRCodeModel.prototype = {
    addData: function (data) { this.dataList.push(new QR8bitByte(data)); },
    isDark: function (row, col) { return this.modules[row][col]; },
    getModuleCount: function () { return this.moduleCount; },
    make: function () {
      this.moduleCount = this.typeNumber * 4 + 17;
      this.modules = new Array(this.moduleCount);
      for (var r = 0; r < this.moduleCount; r++) this.modules[r] = new Array(this.moduleCount);

      this.setupPositionProbePattern(0, 0);
      this.setupPositionProbePattern(this.moduleCount - 7, 0);
      this.setupPositionProbePattern(0, this.moduleCount - 7);
      this.setupAlignment();
      this.setupTimingPattern();
      this.setupTypeInfo(false, 0);
      if (this.typeNumber >= 7) this.setupTypeNumber(false);

      var data = this.createData(this.typeNumber, this.errorCorrectLevel, this.dataList);
      this.mapData(data, 0);
      // Mask selection: try all, choose lowest penalty
      var bestMatrix = this.modules.map(function (row) { return row.slice(); });
      var bestScore = this.getLostPoint(this.modules), bestMask = 0;
      for (var mask = 1; mask <= 7; mask++) {
        // reset and map again
        this.modules = new Array(this.moduleCount);
        for (var r = 0; r < this.moduleCount; r++) this.modules[r] = new Array(this.moduleCount);
        this.setupPositionProbePattern(0, 0);
        this.setupPositionProbePattern(this.moduleCount - 7, 0);
        this.setupPositionProbePattern(0, this.moduleCount - 7);
        this.setupAlignment();
        this.setupTimingPattern();
        this.setupTypeInfo(false, mask);
        if (this.typeNumber >= 7) this.setupTypeNumber(false);
        this.mapData(data, mask);
        var score = this.getLostPoint(this.modules);
        if (score < bestScore) { bestScore = score; bestMask = mask; bestMatrix = this.modules.map(function (row) { return row.slice(); }); }
      }
      this.modules = bestMatrix;
      this.setupTypeInfo(true, bestMask); if (this.typeNumber >= 7) this.setupTypeNumber(true);
    },

    setupPositionProbePattern: function (row, col) {
      for (var r = -1; r <= 7; r++) {
        if (row + r <= -1 || this.moduleCount <= row + r) continue;
        for (var c = -1; c <= 7; c++) {
          if (col + c <= -1 || this.moduleCount <= col + c) continue;
          this.modules[row + r][col + c] =
            (0 <= r && r <= 6 && (c === 0 || c === 6)) ||
            (0 <= c && c <= 6 && (r === 0 || r === 6)) ||
            (2 <= r && r <= 4 && 2 <= c && c <= 4);
        }
      }
    },

    setupAlignment: function () {
      var pos = QRUtil.PATTERN_POSITION_TABLE[this.typeNumber - 1] || [];
      for (var i = 0; i < pos.length; i++) for (var j = 0; j < pos.length; j++) {
        if (this.modules[pos[i]][pos[j]] != null) continue;
        for (var r = -2; r <= 2; r++) for (var c = -2; c <= 2; c++)
          this.modules[pos[i] + r][pos[j] + c] = Math.max(Math.abs(r), Math.abs(c)) !== 1;
      }
    },

    setupTimingPattern: function () {
      for (var r = 8; r < this.moduleCount - 8; r++) {
        if (this.modules[r][6] == null) this.modules[r][6] = (r % 2 === 0);
        if (this.modules[6][r] == null) this.modules[6][r] = (r % 2 === 0);
      }
    },

    setupTypeNumber: function (finalize) {
      var bits = QRUtil.getBCHTypeNumber(this.typeNumber);
      for (var i = 0; i < 18; i++) {
        var mod = (!finalize ? false : ((bits >> i) & 1) === 1);
        this.modules[Math.floor(i / 3)][i % 3 + this.moduleCount - 8 - 3] = mod;
        this.modules[i % 3 + this.moduleCount - 8 - 3][Math.floor(i / 3)] = mod;
      }
    },

    setupTypeInfo: function (finalize, maskPattern) {
      var data = (QRErrorCorrectLevel[this.errorCorrectLevel] << 3) | (maskPattern || 0);
      var bits = QRUtil.getBCHTypeInfo(data);
      for (var i = 0; i < 15; i++) {
        var mod = (!finalize ? false : ((bits >> i) & 1) === 1);
        // vertical
        if (i < 6) this.modules[i][8] = mod;
        else if (i < 8) this.modules[i + 1][8] = mod;
        else this.modules[this.moduleCount - 15 + i][8] = mod;
        // horizontal
        if (i < 8) this.modules[8][this.moduleCount - 1 - i] = mod;
        else if (i < 9) this.modules[8][15 - i] = mod;
        else this.modules[8][14 - i] = mod;
      }
      // Dark module
      this.modules[this.moduleCount - 8][8] = true;
    },

    mapData: function (data, maskPattern) {
      var inc = -1; var row = this.moduleCount - 1; var bitIndex = 0; var byteIndex = 0;
      for (var col = this.moduleCount - 1; col > 0; col -= 2) {
        if (col == 6) col--;
        while (true) {
          for (var c = 0; c < 2; c++) {
            if (this.modules[row][col - c] === null || this.modules[row][col - c] === undefined) {
              var dark = false;
              if (byteIndex < data.length) dark = (((data[byteIndex] >>> (7 - bitIndex)) & 1) === 1);
              var mask = QRUtil.getMask(maskPattern, row, col - c);
              this.modules[row][col - c] = mask ? !dark : dark;
              bitIndex++;
              if (bitIndex === 8) { byteIndex++; bitIndex = 0; }
            }
          }
          row += inc;
          if (row < 0 || this.moduleCount <= row) { row -= inc; inc = -inc; break; }
        }
      }
    },

    createData: function (typeNumber, errorCorrectLevel, dataList) {
      var buffer = new QRBitBuffer();
      for (var i = 0; i < dataList.length; i++) {
        var data = dataList[i];
        buffer.put(4, 4); // Byte mode
        buffer.put(data.getLength(), QRUtil.getLengthInBits(4, typeNumber));
        data.write(buffer);
      }
      // terminator + pad to bytes
      var rsBlocks = QRRSBlock.getRSBlocks(typeNumber, errorCorrectLevel);
      var totalDataCount = 0;
      for (var i = 0; i < rsBlocks.length; i++) totalDataCount += rsBlocks[i].dataCount;
      // drawTo() tries the next version when the text does not fit
      if (buffer.length > totalDataCount * 8) throw new Error("too long");
      // Add terminator
      if (buffer.length + 4 <= totalDataCount * 8) buffer.put(0, 4);
      // pad to byte
      while (buffer.length % 8 !== 0) buffer.putBit(false);
      // padding 0xEC, 0x11
      var PAD0 = 0xEC, PAD1 = 0x11;
      var dataBytes = [];
      for (var i = 0; i < buffer.length / 8; i++) dataBytes.push((buffer.buffer[i]) & 0xff);
      while (dataBytes.length < totalDataCount) dataBytes.push(((dataBytes.length % 2) ? PAD1 : PAD0));

      // Create RS blocks
      var offset = 0;
      var dcdata = [], ecdata = [];
      for (var r = 0; r < rsBlocks.length; r++) {
        var dcCount = rsBlocks[r].dataCount;
        var ecCount = rsBlocks[r].totalCount - dcCount;
        var d = dataBytes.slice(offset, offset + dcCount); offset += dcCount;
        var rsPoly = QRUtil.getErrorCorrectPolynomial(ecCount);
        var rawPoly = new QRPolynomial(d, rsPoly.getLength() - 1);
        var modPoly = rawPoly.mod(rsPoly);
        var ec = new Array(rsPoly.getLength() - 1);
        for (var i = 0; i < ec.length; i++) {
          var modIndex = i + modPoly.getLength() - ec.length;
          ec[i] = (modIndex >= 0) ? modPoly.get(modIndex) : 0;
        }
        dcdata.push(d);
        ecdata.push(ec);
      }

      // Interleave
      var totalCodeCount = 0;
      for (var i = 0; i < rsBlocks.length; i++) totalCodeCount += rsBlocks[i].totalCount;
      var dataArr = new Array(totalCodeCount);
      var idx = 0;
      var maxDcLen = 0, maxEcLen = 0;
      for (var i = 0; i < rsBlocks.length; i++) { maxDcLen = Math.max(maxDcLen, dcdata[i].length); maxEcLen = Math.max(maxEcLen, ecdata[i].length); }
      for (var i = 0; i < maxDcLen; i++) for (var r = 0; r < rsBlocks.length; r++) if (i < dcdata[r].length) dataArr[idx++] = dcdata[r][i];
      for (var i = 0; i < maxEcLen; i++) for (var r = 0; r < rsBlocks.length; r++) if (i < ecdata[r].length) dataArr[idx++] = ecdata[r][i];
      return dataArr;
    },

    getLostPoint: function (matrix) {
      var moduleCount = this.moduleCount, lostPoint = 0;
      // Adjacent modules in row/column in same color
      for (var row = 0; row < moduleCount; row++) {
        for (var col = 0; col < moduleCount; col++) {
          var sameCount = 0, dark = matrix[row][col];
          for (var r = -1; r <= 1; r++) {
            if (row + r < 0 || moduleCount <= row + r) continue;
            for (var c = -1; c <= 1; c++) {
              if (col + c < 0 || moduleCount <= col + c) continue;
              if (r === 0 && c === 0) continue;
              if (dark === matrix[row + r][col + c]) sameCount++;
            }
          }
          if (sameCount > 5) lostPoint += (3 + sameCount - 5);
        }
      }
      // 2x2 blocks
      for (var row = 0; row < moduleCount - 1; row++) {
        for (var col = 0; col < moduleCount - 1; col++) {
          var count = 0;
          if (matrix[row][col]) count++; if (matrix[row + 1][col]) count++;
          if (matrix[row][col + 1]) count++; if (matrix[row + 1][col + 1]) count++;
          if (count === 0 || count === 4) lostPoint += 3;
        }
      }
      // Finder-like patterns
      var finder = [1,0,1,1,1,0,1,0,0,0,0];
      function hasPattern(arr) {
        for (var i = 0; i < arr.length - 10; i++) {
          var ok = true;
          for (var j = 0; j < 11; j++) if ((arr[i + j] ? 1 : 0) !== finder[j]) { ok = false; break; }
          if (ok) return true;
        }
        return false;
      }
      for (var row = 0; row < moduleCount; row++) {
        var r = [];
        for (var col = 0; col < moduleCount; col++) r.push(matrix[row][col]);
        if (hasPattern(r)) lostPoint += 40;
      }
      for (var col = 0; col < moduleCount; col++) {
        var c = [];
        for (var row = 0; row < moduleCount; row++) c.push(matrix[row][col]);
        if (hasPattern(c)) lostPoint += 40;
      }
      // Dark ratio
      var darkCount = 0;
      for (var row = 0; row < moduleCount; row++) for (var col = 0; col < moduleCount; col++) if (matrix[row][col]) darkCount++;
      var ratio = Math.abs(100 * darkCount / (moduleCount * moduleCount) - 50) / 5;
      lostPoint += ratio * 10;
      return lostPoint;
    }
  };

  var QRUtil = {
    PATTERN_POSITION_TABLE: (function () {
      // Alignment pattern positions per version (index 0 = version 1), up to version 10.
      var table = [[],[6,18],[6,22],[6,26],[6,30],[6,34],[6,22,38],[6,24,42],[6,26,46],[6,28,50],[6,30,54]];
      return table;
    })(),
    getBCHTypeInfo: function (data) {
      var d = data << 10;
      var g = 0b10100110111;
      while (QRUtil.getBCHDigit(d) - QRUtil.getBCHDigit(g) >= 0) d ^= (g << (QRUtil.getBCHDigit(d) - QRUtil.getBCHDigit(g)));
      return ((data << 10) | d) ^ 0b101010000010010;
    },
    getBCHTypeNumber: function (data) {
      var d = data << 12;
      var g = 0b1111100100101;
      while (QRUtil.getBCHDigit(d) - QRUtil.getBCHDigit(g) >= 0) d ^= (g << (QRUtil.getBCHDigit(d) - QRUtil.getBCHDigit(g)));
      return (data << 12) | d;
    },
    getBCHDigit: function (data) {
      var digit = 0;
      while (data !== 0) { digit++; data >>>= 1; }
      return digit;
    },
    getMask: function (maskPattern, i, j) {
      switch (maskPattern) {
        case 0: return (i + j) % 2 === 0;
        case 1: return i % 2 === 0;
        case 2: return j % 3 === 0;
        case 3: return (i + j) % 3 === 0;
        case 4: return (Math.floor(i / 2) + Math.floor(j / 3)) % 2 === 0;
        case 5: return ((i * j) % 2) + ((i * j) % 3) === 0;
        case 6: return (((i * j) % 2) + ((i * j) % 3)) % 2 === 0;
        case 7: return (((i + j) % 2) + ((i * j) % 3)) % 2 === 0;
        default: throw new Error("bad mask pattern");
      }
    },
    getLengthInBits: function (mode, type) {
      if (mode === 4) { // Byte
        if (type <= 9) return 8;
        if (type <= 26) return 16;
        return 16;
      }
      throw new Error("mode not supported in this build");
    },
    getErrorCorrectPolynomial: function (ecLength) {
      var poly = new QRPolynomial([1], 0);
      for (var i = 0; i < ecLength; i++) poly = poly.multiply(new QRPolynomial([1, QRMath.gexp(i)], 0));
      return poly;
    }
  };

  // Factory
  function qrcode(typeNumber, errorCorrectLevel) {
    return new QRCodeModel(typeNumber, errorCorrectLevel);
  }

  /* =======================================================================
   * Public wrapper API
   * ======================================================================= */
  var SimpleQR = {
    /**
     * Draw a QR code to an existing <canvas>. Text is written byte by byte, so pass ASCII (URLs are).
     * Throws when the text does not fit into version 10.
     * @param {HTMLCanvasElement} canvas
     * @param {string} text
     * @param {{cell?:number, quiet?:number, ecl?:'L'|'M'|'Q'|'H'}} [opts] cell: pixels per module;
     *   quiet: light border in modules (scanners need 4)
     */
    drawTo: function (canvas, text, opts) {
      opts = opts || {};
      var cell  = Math.max(1, Math.floor(+opts.cell || 8));
      var quiet = opts.quiet == null ? 4 : Math.max(0, Math.floor(+opts.quiet));
      var ecl   = (opts.ecl || 'M').toUpperCase();
      if (!/^[LMQH]$/.test(ecl)) ecl = 'M';

      // Pick smallest typeNumber that fits
      var made = null;
      for (var type = 1; type <= 10 && !made; type++) {
        try {
          var qr = qrcode(type, ecl);
          qr.addData(text);
          qr.make();
          made = qr;
        } catch (e) { /* too long for this version */ }
      }
      if (!made) throw new Error('text too long for a QR code');

      var count  = made.getModuleCount();
      var margin = quiet * cell;
      var qrSize = cell * count + margin * 2;

      canvas.width  = qrSize;
      canvas.height = qrSize;

      var ctx = canvas.getContext('2d');
      ctx.fillStyle = '#fff';
      ctx.fillRect(0,0,qrSize,qrSize);

      ctx.fillStyle = '#000';
      for (var r = 0; r < count; r++) {
        for (var c = 0; c < count; c++) {
          if (made.isDark(r,c)) {
            ctx.fillRect(margin + c*cell, margin + r*cell, cell, cell);
          }
        }
      }
    }
  };

  // expose
  global.SimpleQR = SimpleQR;

})(window);
