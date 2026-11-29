import { DOCUMENT } from '@angular/common';
import { Directive, ElementRef, OnDestroy, OnInit, inject } from '@angular/core';

/**
 * Shows its element at the end of the page's body rather than where it is written, for
 * something that must cover the whole screen, the app's header included: every page sits
 * in a layer beneath that header, and nothing inside a page can rise above it. The element
 * keeps its component's styles and bindings; it is taken out again when it goes.
 */
@Directive({
  selector: '[appToBody]',
  standalone: true,
})
export class ToBodyDirective implements OnInit, OnDestroy {
  private readonly element = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly document = inject(DOCUMENT);

  ngOnInit(): void {
    this.document.body.appendChild(this.element.nativeElement);
  }

  ngOnDestroy(): void {
    this.element.nativeElement.remove();
  }
}
