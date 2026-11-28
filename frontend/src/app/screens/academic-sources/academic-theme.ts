import auraInputtext from '@primeuix/themes/aura/inputtext';
import auraSelect from '@primeuix/themes/aura/select';
import { lexvayDialog } from '../../theme/dialog-tokens';
import { lexvayMessage } from '../../theme/message-tokens';
import { SEGMENTED_TOKENS } from '../../theme/segmented-tokens';
import { lexvaySkeleton } from '../../theme/skeleton-tokens';

/** Component token sets the Academic sources view and its dialog render and the shell does not (registered with registerComponentTokens). */
export const ACADEMIC_TOKENS = {
  ...SEGMENTED_TOKENS,
  dialog: lexvayDialog,
  inputtext: auraInputtext,
  message: lexvayMessage,
  select: auraSelect,
  skeleton: lexvaySkeleton,
};
