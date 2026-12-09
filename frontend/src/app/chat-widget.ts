import { AfterViewChecked, Component, ElementRef, OnInit, ViewChild, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { NavigationEnd, Router } from '@angular/router';
import { HttpClient } from '@angular/common/http';
import { filter } from 'rxjs/operators';

interface ChatMessage {
  role: 'user' | 'assistant';
  content: string;
}

@Component({
  selector: 'app-chat-widget',
  standalone: true,
  imports: [FormsModule],
  template: `
    @if (open()) {
      <div class="chat-backdrop" (click)="close()"></div>
      <div class="chat-panel">
        <div class="chat-header">
          <div>
            <div class="chat-title">AI Coach</div>
            <div class="chat-subtitle">{{ contextLabel() }}</div>
          </div>
          <button class="chat-close" (click)="close()">✕</button>
        </div>
        <div class="chat-messages" #messagesContainer>
          @if (msgs().length === 0) {
            <div class="chat-empty">
              <div class="chat-empty-icon">🎬</div>
              <p>Ask me anything about your reels, metrics, or Instagram growth strategy.</p>
            </div>
          }
          @for (m of msgs(); track $index) {
            <div class="chat-msg"
              [class.chat-msg-user]="m.role === 'user'"
              [class.chat-msg-ai]="m.role === 'assistant'">{{ m.content }}</div>
          }
          @if (loading()) {
            <div class="chat-msg chat-msg-ai chat-thinking">Thinking…</div>
          }
        </div>
        <div class="chat-input-row">
          <textarea class="chat-input" [(ngModel)]="input"
            (keydown)="onKey($event)"
            placeholder="Ask your AI coach…"
            rows="1"
            [disabled]="loading()"></textarea>
          <button class="chat-send" (click)="send()" [disabled]="loading() || !input.trim()">↑</button>
        </div>
      </div>
    }
    <button class="chat-fab" (click)="toggle()" [class.chat-fab-open]="open()" title="AI Coach">
      @if (open()) { ✕ } @else { 💬 }
    </button>
  `,
})
export class ChatWidget implements OnInit, AfterViewChecked {
  @ViewChild('messagesContainer') private messagesEl?: ElementRef<HTMLDivElement>;

  private http = inject(HttpClient);
  private router = inject(Router);

  open = signal(false);
  msgs = signal<ChatMessage[]>([]);
  loading = signal(false);
  input = '';

  private accountId = signal<number | null>(null);
  private reelId = signal<number | null>(null);
  private shouldScroll = false;

  contextLabel = computed(() => {
    if (this.reelId()) return 'Knows this reel\'s data';
    if (this.accountId()) return 'Knows this account\'s data';
    return 'General coach';
  });

  ngOnInit() {
    this.parseRoute(this.router.url);
    this.router.events
      .pipe(filter(e => e instanceof NavigationEnd))
      .subscribe((e: NavigationEnd) => this.parseRoute(e.urlAfterRedirects ?? e.url));
  }

  ngAfterViewChecked() {
    if (this.shouldScroll && this.messagesEl) {
      const el = this.messagesEl.nativeElement;
      el.scrollTop = el.scrollHeight;
      this.shouldScroll = false;
    }
  }

  private parseRoute(url: string) {
    const reelMatch = url.match(/\/reels\/(\d+)/);
    const accountMatch = url.match(/\/accounts\/(\d+)/);
    this.reelId.set(reelMatch ? +reelMatch[1] : null);
    this.accountId.set(accountMatch ? +accountMatch[1] : null);
  }

  toggle() { this.open.update(v => !v); }
  close() { this.open.set(false); }

  onKey(event: KeyboardEvent) {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      this.send();
    }
  }

  send() {
    const text = this.input.trim();
    if (!text || this.loading()) return;
    this.input = '';

    const history = this.msgs().slice(-10);
    this.msgs.update(m => [...m, { role: 'user', content: text }]);
    this.loading.set(true);
    this.shouldScroll = true;

    this.http.post<{ reply: string }>('/api/chat', {
      message: text,
      history,
      accountId: this.accountId(),
      reelId: this.reelId(),
    }).subscribe({
      next: res => {
        this.msgs.update(m => [...m, { role: 'assistant', content: res.reply }]);
        this.loading.set(false);
        this.shouldScroll = true;
      },
      error: () => {
        this.msgs.update(m => [...m, { role: 'assistant', content: 'Sorry, something went wrong. Please try again.' }]);
        this.loading.set(false);
        this.shouldScroll = true;
      },
    });
  }
}
