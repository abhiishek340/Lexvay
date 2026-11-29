import { Origin } from '../core/models';

/**
 * "From Registrar export, export e-2": which source an academic export brought a record in from, and which export. A record
 * created before references named their export says the source alone (AC-2c, D-679).
 */
export function originText(origin: Origin): string {
  return origin.exportId ? `From ${origin.sourceLabel}, export ${origin.exportId}` : `From ${origin.sourceLabel}`;
}

/**
 * The line under a course or a document: its origin, only when it is not the origin the program already shows once at the top
 * (a course a later export added says so; every course of the first export would only repeat the header). Null for a record a
 * person created.
 */
export function rowOrigin(origin: Origin | null, program: Origin | null): string | null {
  if (!origin) { return null; }
  const same = program !== null && program.sourceId === origin.sourceId && program.exportId === origin.exportId;
  return same ? null : originText(origin);
}
