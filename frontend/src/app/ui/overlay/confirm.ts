import { NgTemplateOutlet } from '@angular/common';
import { Component, contentChild, input, model, output } from '@angular/core';
import { LxDialog, LxDialogFooter } from './dialog';

let nextId = 0;

/**
 * A confirmation (D-741): a dialog with `role="alertdialog"`, named by its question and described by its message, which
 * is what a screen reader reads on opening. The screen draws the buttons in an `lxDialogFooter` template and decides what
 * each does; the dialog stays open on a refusal, so the server's answer can be shown in it (D-432).
 *   <lx-confirm header="Change role" [(visible)]="open" closeLabel="Close">…message…<ng-template lxDialogFooter>…</ng-template></lx-confirm>
 * A guard that waits for the answer calls `ask()` and settles it with `answer(true)` from its accept button; any other way
 * of closing (Escape, the close button, the reject button through `answer(false)`) answers false.
 */
@Component({
  selector: 'lx-confirm',
  imports: [NgTemplateOutlet, LxDialog, LxDialogFooter],
  template: `
    <lx-dialog role="alertdialog" [header]="header()" [describedBy]="messageId" [(visible)]="visible" [closeLabel]="closeLabel()"
               [width]="width()" (hidden)="settle(false); hidden.emit()">
      <div [id]="messageId" class="lx-confirm-message"><ng-content /></div>
      @if (footer(); as f) {
        <ng-template lxDialogFooter><ng-container [ngTemplateOutlet]="f.template" /></ng-template>
      }
    </lx-dialog>
  `,
})
export class LxConfirm {
  readonly header = input.required<string>();
  readonly visible = model(false);
  readonly closeLabel = input('Close');
  readonly width = input('30rem');
  readonly hidden = output<void>();

  readonly messageId = `lx-confirm-message-${nextId++}`;
  protected readonly footer = contentChild(LxDialogFooter);
  private pending: ((accepted: boolean) => void) | null = null;

  /** Opens the confirmation and resolves with the answer: true only through `answer(true)`. */
  ask(): Promise<boolean> {
    this.settle(false);
    this.visible.set(true);
    return new Promise((resolve) => { this.pending = resolve; });
  }

  /** The person answered with a button: settles a pending `ask()` and closes. */
  answer(accepted: boolean): void {
    this.settle(accepted);
    this.visible.set(false);
  }

  protected settle(accepted: boolean): void {
    const resolve = this.pending;
    this.pending = null;
    resolve?.(accepted);
  }
}
