import { fail } from './util.js';

export const MAX_BYTES = 10 * 1024 * 1024;
const MAX_SECONDS = 10.5; // 인코더의 프레임 오차 허용
const LONG_SIDE = 1920;
const SHORT_SIDE = 1088; // H.264는 1080을 1088로 저장하는 경우가 있음

const ascii = (bytes, at) => String.fromCharCode(...bytes.subarray(at, at + 4));

function checkPng(bytes, view) {
  const signature = [137, 80, 78, 71, 13, 10, 26, 10];
  if (bytes.length < 45 || signature.some((v, i) => bytes[i] !== v) || ascii(bytes, 12) !== 'IHDR') fail(415, 'invalid_png');
  const width = view.getUint32(16);
  const height = view.getUint32(20);
  if (!width || !height || Math.max(width, height) > LONG_SIDE) fail(415, 'image_too_large');
}

/** [start, end) 안의 MP4 박스 목록 */
function boxes(bytes, view, start, end) {
  const found = [];
  for (let at = start; at + 8 <= end; ) {
    let size = view.getUint32(at);
    let header = 8;
    if (size === 1 && at + 16 <= end) {
      size = Number(view.getBigUint64(at + 8));
      header = 16;
    } else if (size === 0) size = end - at;
    if (size < header || at + size > end) fail(415, 'invalid_mp4');
    found.push({ type: ascii(bytes, at + 4), start: at + header, end: at + size });
    at += size;
  }
  return found;
}

function checkMp4(bytes, view) {
  const children = (box) => boxes(bytes, view, box.start, box.end);
  const child = (box, type) => box && children(box).find((b) => b.type === type);
  const top = boxes(bytes, view, 0, bytes.length);
  const moov = top.find((b) => b.type === 'moov');
  if (top[0]?.type !== 'ftyp' || !moov) fail(415, 'invalid_mp4');

  const mvhd = child(moov, 'mvhd');
  if (!mvhd || mvhd.end - mvhd.start < 32) fail(415, 'invalid_mp4');
  const long = bytes[mvhd.start] === 1;
  const timescale = view.getUint32(mvhd.start + (long ? 20 : 12));
  const duration = long ? Number(view.getBigUint64(mvhd.start + 24)) : view.getUint32(mvhd.start + 16);
  if (!timescale || !duration) fail(415, 'invalid_mp4');
  if (duration / timescale > MAX_SECONDS) fail(415, 'video_too_long');

  let videoTracks = 0;
  for (const trak of children(moov).filter((b) => b.type === 'trak')) {
    const mdia = child(trak, 'mdia');
    const hdlr = child(mdia, 'hdlr');
    if (!hdlr || ascii(bytes, hdlr.start + 8) !== 'vide') continue;
    const stsd = child(child(child(mdia, 'minf'), 'stbl'), 'stsd');
    if (!stsd) fail(415, 'invalid_mp4');
    for (const entry of boxes(bytes, view, stsd.start + 8, stsd.end)) {
      if (!['avc1', 'avc3'].includes(entry.type) || entry.end - entry.start < 28) fail(415, 'video_must_be_h264');
      const width = view.getUint16(entry.start + 24);
      const height = view.getUint16(entry.start + 26);
      if (Math.max(width, height) > LONG_SIDE || Math.min(width, height) > SHORT_SIDE) fail(415, 'video_too_large');
      videoTracks++;
    }
  }
  if (!videoTracks) fail(415, 'invalid_mp4');
}

export function checkMedia(type, bytes) {
  if (bytes.length > MAX_BYTES) fail(413, 'file_too_large');
  const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  if (type === 'image/png') checkPng(bytes, view);
  else if (type === 'video/mp4') checkMp4(bytes, view);
  else fail(415, 'unsupported_type');
}

/** 10MB를 넘는 순간 읽기를 멈춘다 (Content-Length가 없거나 틀려도 안전) */
export async function readLimited(request) {
  if (Number(request.headers.get('content-length')) > MAX_BYTES) fail(413, 'file_too_large');
  if (!request.body) fail(400, 'empty_file');
  const chunks = [];
  let size = 0;
  for await (const chunk of request.body) {
    size += chunk.length;
    if (size <= MAX_BYTES) chunks.push(chunk); // 초과분은 버리고 끝까지 읽어 연결을 정상 종료
  }
  if (size > MAX_BYTES) fail(413, 'file_too_large');
  const bytes = new Uint8Array(size);
  let at = 0;
  for (const chunk of chunks) {
    bytes.set(chunk, at);
    at += chunk.length;
  }
  return bytes;
}
