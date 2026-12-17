# S-Lock

Android camera prototype with CameraX recording and offline two-pass video stabilization using FFmpeg's `vidstabdetect` / `vidstabtransform` filters.

## Build
Pushes to `main` trigger GitHub Actions. The debug APK is uploaded as the `S-Lock-debug` workflow artifact.

## Important limitations
- Stabilization is **post-recording**, not live preview stabilization.
- The output is cropped/zoomed to hide borders created by frame warping; stronger smoothing can crop more.
- This is an initial prototype. Performance and FFmpeg filter availability must be verified on a real device.
- No gyro, OIS, or hardware EIS is required by the stabilization pass.
