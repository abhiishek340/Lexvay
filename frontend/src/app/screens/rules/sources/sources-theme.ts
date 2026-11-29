import auraInputtext from '@primeuix/themes/aura/inputtext';
import auraSelect from '@primeuix/themes/aura/select';
import auraTextarea from '@primeuix/themes/aura/textarea';
import { lexvayMessage } from '../../../theme/message-tokens';
import { lexvaySkeleton } from '../../../theme/skeleton-tokens';
import { lexvayTabs } from '../../../theme/tabs-tokens';

/** Component token sets the Sources view and its two dialogs render and the shell does not (registered with registerComponentTokens). */
export const SOURCES_TOKENS = {
  inputtext: auraInputtext,
  message: lexvayMessage,
  select: auraSelect,
  skeleton: lexvaySkeleton,
  tabs: lexvayTabs,
  textarea: auraTextarea,
};
