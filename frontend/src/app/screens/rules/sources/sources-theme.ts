import auraInputtext from '@primeuix/themes/aura/inputtext';
import auraSelect from '@primeuix/themes/aura/select';
import { lexvayTabs } from '../../../theme/tabs-tokens';

/** Component token sets the Sources view and its two dialogs render and the shell does not (registered with registerComponentTokens). */
export const SOURCES_TOKENS = {
  inputtext: auraInputtext,
  select: auraSelect,
  tabs: lexvayTabs,
};
