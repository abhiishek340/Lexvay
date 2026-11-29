import auraAccordion from '@primeuix/themes/aura/accordion';
import auraAutocomplete from '@primeuix/themes/aura/autocomplete';
import auraConfirmdialog from '@primeuix/themes/aura/confirmdialog';
import auraDatepicker from '@primeuix/themes/aura/datepicker';
import auraInputnumber from '@primeuix/themes/aura/inputnumber';
import auraInputtext from '@primeuix/themes/aura/inputtext';
import auraListbox from '@primeuix/themes/aura/listbox';
import auraSelect from '@primeuix/themes/aura/select';
import { lexvayChip } from '../../theme/chip-tokens';
import { lexvayDatatable } from '../../theme/datatable-tokens';
import { lexvayDialog } from '../../theme/dialog-tokens';
import { lexvayTabs } from '../../theme/tabs-tokens';

/** Component token sets the Rules screen renders and the shell does not (registered with registerComponentTokens, D-246). */
export const RULES_TOKENS = {
  accordion: auraAccordion,
  /** The search terms cell: AutoComplete in multiple mode without suggestions, its entries as chips (F7c). */
  autocomplete: { ...auraAutocomplete, chip: { ...auraAutocomplete.chip, borderRadius: '6px' } },
  chip: lexvayChip,
  confirmdialog: auraConfirmdialog,
  datatable: lexvayDatatable,
  datepicker: auraDatepicker,
  dialog: lexvayDialog,
  inputnumber: auraInputnumber,
  inputtext: auraInputtext,
  listbox: auraListbox,
  select: auraSelect,
  tabs: lexvayTabs,
};
