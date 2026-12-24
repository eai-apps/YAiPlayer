import { InjectionToken, type Signal, type TemplateRef } from '@angular/core';

/** Context handed to the host's programme template. */
export interface FullscreenProgrammeContext {
    readonly open: Signal<boolean>;
    /** Closes the panel, e.g. after the host started an archive programme. */
    readonly close: () => void;
}

/**
 * YAiPlayer desktop: a host that has a programme guide for the playing
 * channel provides this token and gets a "Programme" button plus a slide-in
 * panel inside the player's fullscreen surface (what was on, what will be on,
 * and archive playback), so the guide is reachable without leaving
 * fullscreen.
 */
export interface FullscreenProgrammeHost {
    readonly programmeTemplate: Signal<TemplateRef<FullscreenProgrammeContext> | null>;
    readonly programmeTitle?: Signal<string>;
}

export const FULLSCREEN_PROGRAMME = new InjectionToken<FullscreenProgrammeHost>(
    'FULLSCREEN_PROGRAMME'
);
