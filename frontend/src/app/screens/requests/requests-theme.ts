import auraSelect from '@primeuix/themes/aura/select';
import { lexvayDatatable } from '../../theme/datatable-tokens';
import { SEGMENTED_TOKENS } from '../../theme/segmented-tokens';
import { lexvayToggleswitch } from '../../theme/toggleswitch-tokens';

/** Component token sets the inbox and its answer drawer render (registered with registerComponentTokens). */
export const REQUESTS_TOKENS = {
  ...SEGMENTED_TOKENS,
  datatable: lexvayDatatable, select: auraSelect, toggleswitch: lexvayToggleswitch,
};
