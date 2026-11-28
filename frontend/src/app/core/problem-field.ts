/**
 * Which field of a form a problem detail is about, when its words name one; otherwise the form shows it above its
 * fields. Apart from problem.ts because only the dialogs of lazy screens use it, so the initial bundle does not carry it.
 */
export function problemFieldOf<F extends string>(detail: string, words: readonly { field: F; pattern: RegExp }[]): F | null {
  return words.find(({ pattern }) => pattern.test(detail))?.field ?? null;
}
