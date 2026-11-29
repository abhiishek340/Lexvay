import auraConfirmdialog from '@primeuix/themes/aura/confirmdialog';
import auraMenu from '@primeuix/themes/aura/menu';
import auraSelect from '@primeuix/themes/aura/select';
import { lexvayDatatable } from '../../theme/datatable-tokens';
import { lexvayDialog } from '../../theme/dialog-tokens';

/** Component token sets People renders, its dialogs included (registered by the screen with registerComponentTokens). */
export const PEOPLE_TOKENS = {
  confirmdialog: auraConfirmdialog, datatable: lexvayDatatable, dialog: lexvayDialog, menu: auraMenu, select: auraSelect,
};
