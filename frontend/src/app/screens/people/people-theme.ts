import auraIconfield from '@primeuix/themes/aura/iconfield';
import auraInputtext from '@primeuix/themes/aura/inputtext';
import auraMenu from '@primeuix/themes/aura/menu';
import auraSelect from '@primeuix/themes/aura/select';
import { lexvayDatatable } from '../../theme/datatable-tokens';
import { lexvayMessage } from '../../theme/message-tokens';
import { lexvaySkeleton } from '../../theme/skeleton-tokens';

/** Component token sets People renders, its dialogs included (registered by the screen with registerComponentTokens). */
export const PEOPLE_TOKENS = {
  datatable: lexvayDatatable, iconfield: auraIconfield,
  inputtext: auraInputtext, menu: auraMenu, message: lexvayMessage, select: auraSelect, skeleton: lexvaySkeleton,
};
