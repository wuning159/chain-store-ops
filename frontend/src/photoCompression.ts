const MAX_SOURCE_BYTES = 30 * 1024 * 1024
const MAX_UPLOAD_BYTES = 2 * 1024 * 1024
const MAX_EDGE = 1920
const JPEG_TYPE = 'image/jpeg'
const JPEG_QUALITIES = [0.84, 0.72, 0.6]
const RESIZE_STEPS = [1, 0.75]
const DECODE_ERROR = '无法读取这张照片，请重新选择一张完整的 JPEG、PNG 或 WebP 照片。'
const ENCODE_ERROR = '这张照片无法压缩，请重新选择一张较小的照片。'

function hasSignature(bytes: Uint8Array, signature: number[], offset = 0) {
  return signature.every((byte, index) => bytes[offset + index] === byte)
}

async function photoType(file: File) {
  const bytes = new Uint8Array(await file.slice(0, 12).arrayBuffer())
  if (hasSignature(bytes, [0xff, 0xd8, 0xff])) return JPEG_TYPE
  if (hasSignature(bytes, [0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a])) return 'image/png'
  if (hasSignature(bytes, [0x52, 0x49, 0x46, 0x46]) && hasSignature(bytes, [0x57, 0x45, 0x42, 0x50], 8)) return 'image/webp'
  throw new Error('请选择 JPEG、PNG 或 WebP 格式的照片。')
}

async function openPhoto(file: File) {
  if (typeof createImageBitmap === 'function') {
    const bitmap = await createImageBitmap(file, { imageOrientation: 'from-image' })
    return { source: bitmap, width: bitmap.width, height: bitmap.height, close: () => bitmap.close() }
  }

  const url = URL.createObjectURL(file)
  const image = new Image()
  image.src = url
  try {
    await image.decode()
    return { source: image, width: image.naturalWidth, height: image.naturalHeight, close: () => URL.revokeObjectURL(url) }
  } catch (error) {
    URL.revokeObjectURL(url)
    throw error
  }
}

async function compress(source: CanvasImageSource, width: number, height: number) {
  const canvas = document.createElement('canvas')
  const context = canvas.getContext('2d', { alpha: false })
  if (!context) throw new Error(ENCODE_ERROR)

  const fit = Math.min(1, MAX_EDGE / Math.max(width, height))
  try {
    for (const step of RESIZE_STEPS) {
      canvas.width = Math.max(1, Math.round(width * fit * step))
      canvas.height = Math.max(1, Math.round(height * fit * step))
      // JPEG 没有透明通道，白底避免透明区域显示为黑色。
      context.fillStyle = '#fff'
      context.fillRect(0, 0, canvas.width, canvas.height)
      context.drawImage(source, 0, 0, canvas.width, canvas.height)
      for (const quality of JPEG_QUALITIES) {
        const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, JPEG_TYPE, quality))
        if (blob?.type === JPEG_TYPE && blob.size > 0 && blob.size <= MAX_UPLOAD_BYTES) return blob
      }
    }
    throw new Error(ENCODE_ERROR)
  } finally {
    canvas.width = 0
    canvas.height = 0
  }
}

export async function prepareEvidencePhoto(file: File): Promise<File> {
  if (file.size > MAX_SOURCE_BYTES) throw new Error('请选择不超过 30 MiB 的照片。')
  const type = await photoType(file)
  const typedFile = file.type === type ? file : new File([file], file.name, { type, lastModified: file.lastModified })
  const photo = await openPhoto(typedFile).catch(() => { throw new Error(DECODE_ERROR) })
  try {
    if (!photo.width || !photo.height) throw new Error(DECODE_ERROR)
    if (Math.max(photo.width, photo.height) <= MAX_EDGE && file.size <= MAX_UPLOAD_BYTES) return typedFile

    const jpeg = await compress(photo.source, photo.width, photo.height).catch(() => { throw new Error(ENCODE_ERROR) })
    const name = file.name.replace(/\.[^.]+$/, '') || 'photo'
    return new File([jpeg], `${name}.jpg`, { type: JPEG_TYPE, lastModified: file.lastModified })
  } finally {
    photo.close()
  }
}
