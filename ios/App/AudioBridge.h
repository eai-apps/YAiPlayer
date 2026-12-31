// Copyright (C) 2026 YAi. All rights reserved.
#import <MobileVLCKit/MobileVLCKit.h>
static inline void YAiPlayerTone(VLCMediaPlayer *player, BOOL active, const double *bands) {
    player.equalizerEnabled = active;
    if (!active || !bands) return;
    player.preAmplification = bands[0];
    for (int i = 0; i < 10; ++i) [player setAmplification:bands[i + 1] forBand:i];
}

static inline void YAiPlayerConfigureMedia(VLCMediaPlayer *player, NSURL *url, BOOL compress, NSString *agent, NSString *referrer, BOOL live) {
    VLCMedia *media = [[VLCMedia alloc] initWithURL:url];
    if (agent.length) [media addOption:[@":http-user-agent=" stringByAppendingString:agent]];
    if (referrer.length) [media addOption:[@":http-referrer=" stringByAppendingString:referrer]];
    if (live) [media addOption:@":network-caching=1500"];
    if (compress) {
        [media addOption:@":audio-filter=compressor"];
        [media addOption:@":compressor-threshold=-18"];
        [media addOption:@":compressor-ratio=3"];
        [media addOption:@":compressor-makeup-gain=4"];
    }
    player.media = media;
}

/// Растянуть картинку 4:3 на 16:9 или вернуть как есть.
static inline void YAiPlayerWide(VLCMediaPlayer *player, BOOL wide) {
    player.videoAspectRatio = wide ? (char *)"16:9" : NULL;
}

static inline void YAiPlayerRecord(VLCMediaPlayer *player, NSString *_Nullable folder) {
    if (folder) { [player startRecordingAtPath:folder]; } else { [player stopRecording]; }
}
