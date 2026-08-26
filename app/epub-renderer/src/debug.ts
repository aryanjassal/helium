const DEBUG_ENABLED = false;

export function debugLog(label: string, value: unknown): void {
  if (!DEBUG_ENABLED) return;
  console.debug(`[HeliumEpub] ${label}`, value);
}
