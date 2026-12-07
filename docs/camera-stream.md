# GK3 Pro camera stream: findings

Reverse-engineered with the UniFormation GK3 Pro (firmware V1.5.1, SDCP V3). The implementation is in
`dev.unimiro.camera`; this note records what the printer does and why the code looks the way it does.

## Protocol

- WebSocket `ws://<printer-ip>:3030/websocket`, Cmd 386 `{"Enable": 1}` answers with `rtsp://<printer-ip>:554/video`.
  `{"Enable": 0}` frees the slot. Only TCP 554 (RTSP) and 3030 are open; there is no HTTP/MJPEG endpoint.
- Video works only over WLAN. Over the RJ45 cable the RTSP session starts but no RTP packets arrive.
- RTSP SETUP must ask for `RTP/AVP/UDP;unicast;client_port=...` (plain `RTP/AVP` yields nothing).
  The SDP has payload type 96, `H264/9000` (not 90000) and no `fmtp`/`sprop-parameter-sets`.
- RTP packets are at most about 914 bytes, ~3-4 Mbit/s, ~15-25 fps, sequence loss normally 0. The marker bit is never set.

## Packetization quirks (what `H264Depacketizer` fixes)

The printer cuts its raw Annex-B byte stream into RTP packets without following RFC 6184:

1. **FU-A with an Annex-B payload.** Indicator `0x1c`, FU header `0x80` (start) / `0x00` / `0x40` (end), where the "NAL
   header" byte is the first `0x00` of an Annex-B start code and the payload contains `00 00 01 <NAL header>`. Writing the
   reconstructed header byte and the payload unchanged restores the printer's byte stream. Fragments are not aligned with
   NAL starts, so NAL boundaries must be found in the byte stream (`AnnexBGate`).
2. **Plain Annex-B packets.** SPS, PPS and some slices arrive as whole packets whose payload starts with
   `00 00 00 01` (RTP "type 0", reserved in RFC 6184). Standard depacketizers, and this code until the fix, drop them.
   That removes the SPS/PPS and random slices, which looked like "no SPS/PPS" and "frames dropped by the sender" and made
   every later picture smear. Both kinds must be written unchanged.

## Stream structure

- 1280x720, High profile, level 3.1, CABAC, VUI present, `log2_max_frame_num` 10, POC type 2, one reference frame.
- One slice per frame (first_mb 0). IDR with SPS+PPS roughly every 50-60 frames; everything else is P (no B frames).
- The sender drops a frame now and then (small `frame_num` gaps); the decoder copes with those.
- Each slice ends 5-7 bytes "short" for ffmpeg (overread at the last macroblock). It is in every slice, so it is the encoder's
  slice termination; at most the bottom-right macroblock is affected.
- About 8 % of frames show the picture rolled vertically for up to ~0.6 s. These frames decode without extra errors and do
  not coincide with lost frames, so this is most likely a camera/encoder sync glitch on the printer, not a client problem.

## Loss handling

After an RTP sequence gap, `H264Depacketizer` skips to the next packet that begins a NAL and reports the loss; `AnnexBGate`
discards the damaged NAL and passes no slice until the next IDR (the player keeps its last picture instead of smearing).

## Stream slots

The printer allows 2 streams. A session that does not end with TEARDOWN keeps its slot, and `Enable: 0` does not free it;
then often only a printer restart helps. In `camera.mode=direct` the player owns the session, so a player that has to be
killed leaves its slot taken; `relay` mode ends its own session itself. See `CameraGuard` and the camera rules in `CLAUDE.md`.

## Analysis hints

- Judge decode quality by ffmpeg errors and by comparing frames with a known-good frame. Mean luma difference against the
  first frame is misleading: the first frame can be a partial one, and error concealment repeats the last picture.
- A capture needs one clean session (TEARDOWN, cooldown). Recording the received RTP packets with their sequence numbers
  (`[u16 length][packet]`) and reassembling offline is what exposed the plain Annex-B packets.
