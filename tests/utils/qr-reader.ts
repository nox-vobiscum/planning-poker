/**
 * Reads a QR code back into text, written from the specification (ISO/IEC 18004) and sharing nothing with qr.js, so a
 * wrong table there cannot hide here. Strict on purpose: error correction data must be valid, nothing is repaired.
 * Covers what qr.js draws: byte mode, versions 1 to 10.
 */
type Level = 'L' | 'M' | 'Q' | 'H';

// [error correction codewords per block, number of blocks] for versions 1 to 10
const BLOCKS: Record<Level, [number, number][]> = {
  L: [[7, 1], [10, 1], [15, 1], [20, 1], [26, 1], [18, 2], [20, 2], [24, 2], [30, 2], [18, 4]],
  M: [[10, 1], [16, 1], [26, 1], [18, 2], [24, 2], [16, 4], [18, 4], [22, 4], [22, 5], [26, 5]],
  Q: [[13, 1], [22, 1], [18, 2], [26, 2], [18, 4], [24, 4], [18, 6], [22, 6], [20, 8], [24, 8]],
  H: [[17, 1], [28, 1], [22, 2], [16, 4], [22, 4], [28, 4], [26, 5], [26, 6], [24, 8], [28, 8]],
};
const LEVEL_BITS: Record<number, Level> = { 1: 'L', 0: 'M', 3: 'Q', 2: 'H' };
const MASKS: ((r: number, c: number) => boolean)[] = [
  (r, c) => (r + c) % 2 === 0, r => r % 2 === 0, (_r, c) => c % 3 === 0, (r, c) => (r + c) % 3 === 0,
  (r, c) => (Math.floor(r / 2) + Math.floor(c / 3)) % 2 === 0, (r, c) => (r * c) % 2 + (r * c) % 3 === 0,
  (r, c) => ((r * c) % 2 + (r * c) % 3) % 2 === 0, (r, c) => ((r + c) % 2 + (r * c) % 3) % 2 === 0,
];

function assert(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error('unreadable QR code: ' + message);
}

function gfMultiply(a: number, b: number): number {
  let result = 0;
  for (let x = a, y = b; y; y >>= 1) { if (y & 1) result ^= x; x = x & 0x80 ? (x << 1) ^ 0x11d : x << 1; }
  return result;
}

function formatWord(data: number): number {
  let rest = data << 10;
  for (let bit = 14; bit >= 10; bit--) if (rest & (1 << bit)) rest ^= 0x537 << (bit - 10);
  return ((data << 10) | rest) ^ 0x5412;
}

function alignmentCentres(version: number, size: number): number[] {
  if (version === 1) return [];
  return version < 7 ? [6, size - 7] : [6, (size - 1) / 2, size - 7];
}

/** rows: '1' for a dark module, '0' for a light one, without the quiet zone. */
export function readQr(rows: string[]): { text: string; version: number; level: Level } {
  const size = rows.length, version = (size - 17) / 4;
  assert(Number.isInteger(version) && version >= 1 && version <= 10 && rows.every(row => row.length === size), 'size ' + size);
  const dark = (r: number, c: number) => rows[r]![c] === '1';
  const reserved = Array.from({ length: size }, () => new Array<boolean>(size).fill(false));
  const expectModule = (r: number, c: number, on: boolean, what: string) => {
    if (r < 0 || c < 0 || r >= size || c >= size) return;
    reserved[r]![c] = true;
    assert(dark(r, c) === on, `${what} at ${r},${c}`);
  };

  for (const [top, left] of [[0, 0], [0, size - 7], [size - 7, 0]] as const) {
    for (let r = -1; r <= 7; r++) for (let c = -1; c <= 7; c++) {
      const ring = Math.max(Math.abs(r - 3), Math.abs(c - 3));
      expectModule(top + r, left + c, ring !== 2 && ring !== 4, 'finder pattern');
    }
  }
  const centres = alignmentCentres(version, size);
  for (const r of centres) for (const c of centres) {
    if ((r === 6 && (c === 6 || c === size - 7)) || (c === 6 && r === size - 7)) continue;
    for (let y = -2; y <= 2; y++) for (let x = -2; x <= 2; x++) {
      expectModule(r + y, c + x, Math.max(Math.abs(y), Math.abs(x)) !== 1, 'alignment pattern');
    }
  }
  for (let i = 8; i < size - 8; i++) {
    expectModule(6, i, i % 2 === 0, 'timing pattern');
    expectModule(i, 6, i % 2 === 0, 'timing pattern');
  }

  // Format information: two copies, most significant bit first
  const first = [0, 1, 2, 3, 4, 5, 7, 8].map(c => [8, c]).concat([7, 5, 4, 3, 2, 1, 0].map(r => [r, 8]));
  const second = Array.from({ length: 7 }, (_, i) => [size - 1 - i, 8]).concat(Array.from({ length: 8 }, (_, i) => [8, size - 8 + i]));
  const word = (cells: number[][]) => cells.reduce((value, [r, c]) => {
    reserved[r!]![c!] = true;
    return value * 2 + Number(dark(r!, c!));
  }, 0);
  const format = word(first);
  assert(format === word(second), 'the two format copies differ');
  const data = Array.from({ length: 32 }, (_, i) => i).find(i => formatWord(i) === format);
  assert(data !== undefined, 'invalid format information');
  const level = LEVEL_BITS[data >> 3]!, mask = MASKS[data & 7]!;
  expectModule(size - 8, 8, true, 'dark module');
  if (version >= 7) {
    let rest = version << 12;
    for (let bit = 17; bit >= 12; bit--) if (rest & (1 << bit)) rest ^= 0x1f25 << (bit - 12);
    const bits = (version << 12) | rest;
    for (let i = 0; i < 18; i++) {
      const on = ((bits >> i) & 1) === 1, a = Math.floor(i / 3), b = size - 11 + i % 3;
      expectModule(a, b, on, 'version information');
      expectModule(b, a, on, 'version information');
    }
  }

  // Codewords: two columns at a time from the right, alternating upwards and downwards
  const bits: number[] = [];
  let upwards = true;
  for (let right = size - 1; right > 0; right -= 2) {
    if (right === 6) right = 5;
    for (let i = 0; i < size; i++) for (const c of [right, right - 1]) {
      const r = upwards ? size - 1 - i : i;
      if (!reserved[r]![c]) bits.push(Number(dark(r, c) !== mask(r, c)));
    }
    upwards = !upwards;
  }
  const total = Math.floor(bits.length / 8);
  const codewords = Array.from({ length: total }, (_, i) => parseInt(bits.slice(i * 8, i * 8 + 8).join(''), 2));

  // Undo the interleaving; the longer blocks come last
  const [ecLength, count] = BLOCKS[level][version - 1]!;
  const shortData = Math.floor(total / count) - ecLength, shortBlocks = count - total % count;
  const blocks = Array.from({ length: count }, () => [] as number[]);
  let next = 0;
  for (let i = 0; i <= shortData; i++) for (let b = 0; b < count; b++) {
    if (i < shortData || b >= shortBlocks) blocks[b]!.push(codewords[next++]!);
  }
  const payload = blocks.flat();
  for (let i = 0; i < ecLength; i++) for (const block of blocks) block.push(codewords[next++]!);
  for (const block of blocks) {
    for (let i = 0, root = 1; i < ecLength; i++, root = gfMultiply(root, 2)) {
      assert(block.reduce((sum, value) => gfMultiply(sum, root) ^ value, 0) === 0, 'error correction does not match');
    }
  }

  const stream = payload.map(value => value.toString(2).padStart(8, '0')).join('');
  assert(stream.startsWith('0100'), 'not byte mode');
  const start = version < 10 ? 12 : 20;
  const length = parseInt(stream.slice(4, start), 2);
  assert(start + length * 8 <= stream.length, 'length exceeds the data');
  const bytes = Array.from({ length }, (_, i) => parseInt(stream.slice(start + i * 8, start + i * 8 + 8), 2));
  return { text: Buffer.from(bytes).toString('utf8'), version, level };
}
