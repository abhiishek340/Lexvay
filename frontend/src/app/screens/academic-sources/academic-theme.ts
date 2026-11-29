import auraSelect from '@primeuix/themes/aura/select';
import { SEGMENTED_TOKENS } from '../../theme/segmented-tokens';

/** Component token sets the Academic sources view and its dialog render and the shell does not (registered with registerComponentTokens). */
export const ACADEMIC_TOKENS = {
  ...SEGMENTED_TOKENS,
  select: auraSelect,
};
