import { Component } from '@angular/core';
import { CURRICULUM_NOTICE } from '../core/privacy';

/** The privacy notice of PRIV-1, one line in meta type, on every screen where a document or a comment goes in. */
@Component({
  selector: 'lx-curriculum-notice',
  template: `<p class="lx-meta" data-testid="curriculum-notice">{{ text }}</p>`,
})
export class CurriculumNotice {
  protected readonly text = CURRICULUM_NOTICE;
}
