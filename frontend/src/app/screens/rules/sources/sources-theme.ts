import auraInputtext from '@primeuix/themes/aura/inputtext';
import auraSelect from '@primeuix/themes/aura/select';
import { lexvayDialog } from '../../../theme/dialog-tokens';
import { lexvayTabs } from '../../../theme/tabs-tokens';

/** Component token sets the Sources view and its two dialogs render and the shell does not (registered with registerComponentTokens). */
export const SOURCES_TOKENS = {
  dialog: lexvayDialog,
  inputtext: auraInputtext,
  select: auraSelect,
  tabs: lexvayTabs,
};
