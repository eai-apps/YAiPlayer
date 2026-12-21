export interface RetryState {
  attempt: number;
  max: number;
}

export function nextRetryDelay(attempt: number): number {
  if (attempt <= 0) return 500;
  if (attempt === 1) return 1500;
  return 3500;
}

export function shouldRetry(attempt: number, max: number): boolean {
  return attempt < max;
}

export function createRetry(max?: number): RetryState {
  return { attempt: 0, max: max || 3 };
}
