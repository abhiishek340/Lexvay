import { lexvayDialog } from '../../theme/dialog-tokens';
import { lexvayTabs } from '../../theme/tabs-tokens';

/**
 * Component token sets the Review screen renders and the shell does not (registered with registerComponentTokens). The
 * DecisionBar and the DocumentViewer register their own.
 */
export const REVIEW_TOKENS = {
  dialog: lexvayDialog,
  tabs: lexvayTabs,
};
