import { Channel, EpgProgram } from '@iptvnator/shared/interfaces';
import {
    buildM3uCatchupUrl,
    canBuildM3uCatchup,
} from './catchup-template.utils';

const XMLTV_TIMESTAMP_PATTERN =
    /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})\s*([+-]\d{2})(\d{2})$/;

type CatchupSupportMode = 'none' | 'source' | 'shift';

export function getM3uArchiveDays(
    channel: Pick<Channel, 'tvg' | 'timeshift' | 'catchup'> | null | undefined
): number {
    const value = getFirstNonBlankValue(
        channel?.catchup?.days,
        channel?.timeshift,
        channel?.tvg?.rec
    );
    const days = Math.max(0, Number(value ?? 0) || 0);
    if (days > 0) return days;
    // A `catchup` type or template without `catchup-days` still marks a
    // channel with archive (Android player); assume the usual week.
    return channel?.catchup?.type?.trim() || channel?.catchup?.source?.trim()
        ? 7
        : 0;
}

export function isM3uCatchupPlaybackSupported(
    channel: Channel | null | undefined
): boolean {
    return getM3uCatchupSupportMode(channel) !== 'none';
}

export function resolveM3uCatchupUrl(
    channel: Channel | null | undefined,
    program: Pick<EpgProgram, 'start' | 'startTimestamp'> &
        Partial<Pick<EpgProgram, 'stop' | 'stopTimestamp'>>,
    nowTimestampSeconds = Math.floor(Date.now() / 1000)
): string | null {
    if (getM3uCatchupSupportMode(channel) === 'none' || !channel) {
        return null;
    }

    const startTimestamp = getEpgProgramTimestampSeconds(
        program.start,
        program.startTimestamp
    );
    if (startTimestamp === null) {
        return null;
    }
    const stopTimestamp = program.stop
        ? getEpgProgramTimestampSeconds(program.stop, program.stopTimestamp)
        : null;

    const normalizedNow =
        Number.isFinite(nowTimestampSeconds) && nowTimestampSeconds > 0
            ? Math.floor(nowTimestampSeconds)
            : Math.floor(Date.now() / 1000);

    const url = buildM3uCatchupUrl(
        channel.url?.trim() ?? '',
        channel.catchup?.type,
        channel.catchup?.source,
        startTimestamp * 1000,
        (stopTimestamp ?? startTimestamp + 3600) * 1000,
        normalizedNow * 1000
    );
    return url && isHttpUrl(url) ? url : null;
}

/**
 * End of an M3U catch-up URL's archive window in epoch seconds: its `lutc`
 * parameter, the moment `resolveM3uCatchupUrl` built it. The stream runs
 * from the programme's start (`utc`) up to then. Null without the param.
 */
export function getM3uCatchupWindowEndSeconds(
    playbackUrl: string | null | undefined
): number | null {
    try {
        const lutc = Number(
            new URL(playbackUrl ?? '').searchParams.get('lutc') ?? ''
        );
        return Number.isFinite(lutc) && lutc > 0 ? lutc : null;
    } catch {
        return null;
    }
}

function getM3uCatchupSupportMode(
    channel: Channel | null | undefined
): CatchupSupportMode {
    if (getM3uArchiveDays(channel) <= 0) {
        return 'none';
    }
    const source = channel?.catchup?.source?.trim() ?? '';
    const streamUrl = channel?.url?.trim() ?? '';
    if (!canBuildM3uCatchup(streamUrl, channel?.catchup?.type, source)) {
        return 'none';
    }
    return source ? 'source' : 'shift';
}

function getEpgProgramTimestampSeconds(
    dateValue: string,
    unixTimestampValue?: number | string | null
): number | null {
    const unixTimestamp = Number.parseInt(String(unixTimestampValue ?? ''), 10);
    if (Number.isFinite(unixTimestamp) && unixTimestamp > 0) {
        return unixTimestamp;
    }

    const parsed = Date.parse(dateValue);
    if (Number.isFinite(parsed)) {
        return Math.floor(parsed / 1000);
    }

    const match = dateValue.match(XMLTV_TIMESTAMP_PATTERN);
    if (!match) {
        return null;
    }

    const [, year, month, day, hour, minute, offsetHours, offsetMinutes] =
        match;
    const utcMillis = Date.UTC(
        Number(year),
        Number(month) - 1,
        Number(day),
        Number(hour),
        Number(minute)
    );
    // Derive the sign from the string: for offsets like "-0030" the hour part
    // is "-00", and Number("-00") === -0, so Math.sign() would drop the
    // minutes' sign and yield a zero offset instead of -30 minutes.
    const offsetSign = offsetHours.startsWith('-') ? -1 : 1;
    const offsetTotalMinutes =
        offsetSign *
        (Math.abs(Number(offsetHours)) * 60 + Number(offsetMinutes));

    return Math.floor((utcMillis - offsetTotalMinutes * 60_000) / 1000);
}

export function setCatchupQueryParams(
    rawUrl: string,
    params: Record<'utc' | 'lutc', number>
): string | null {
    try {
        const url = new URL(rawUrl.trim());
        url.searchParams.set('utc', String(params.utc));
        url.searchParams.set('lutc', String(params.lutc));
        return url.toString();
    } catch {
        return null;
    }
}

function isHttpUrl(value: string): boolean {
    if (!value) {
        return false;
    }

    try {
        const url = new URL(value);
        return url.protocol === 'http:' || url.protocol === 'https:';
    } catch {
        return false;
    }
}

function getFirstNonBlankValue(
    ...values: Array<string | null | undefined>
): string | undefined {
    return values.find(
        (value): value is string => value != null && value.trim() !== ''
    );
}
