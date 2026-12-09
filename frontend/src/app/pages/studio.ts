import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { errorText } from '../api';
import { ProjectSummary, STATUS_LABELS, Storyboard, StudioApi, Template, VoiceLine } from '../studio-api';

/** A voice line as written in a template's "voice_lines" array. */
interface TemplateLine {
  scene?: number;
  offset?: number;
  start?: number;
  end?: number;
  text?: string;
  caption?: string;
}

@Component({
  selector: 'app-studio',
  imports: [RouterLink, DatePipe, DecimalPipe, FormsModule],
  template: `
    <div class="header">
      <h1>Reel Studio</h1>
      <p class="muted">
        Build an explainer reel from a storyboard, add AI voice or your own, download the MP4, and after
        posting link it back here so the coach can analyse it.
      </p>
    </div>

    @if (error()) {
      <div class="alert">{{ error() }}</div>
    }

    <section class="card">
      <h2>Start a new reel</h2>
      <div class="grid">
        <!-- Upload your own reel card -->
        <button class="card link tpl upload-card" (click)="showUpload.set(!showUpload())" [disabled]="busy()">
          <b>📹 Upload your reel</b>
          <span class="small muted">Add voice & script to an existing video. Optionally provide a storyboard.</span>
        </button>
        @for (t of templates(); track t.id) {
          <button class="card link tpl" (click)="create(t.id)" [disabled]="busy()">
            <b>{{ t.title }}</b>
            <span class="small muted">{{ t.description }}</span>
          </button>
        }
        <button class="card link tpl" (click)="create()" [disabled]="busy()">
          <b>Blank storyboard</b>
          <span class="small muted">One title scene. Add your own scenes in the editor.</span>
        </button>
      </div>

      <!-- Upload form panel -->
      @if (showUpload()) {
        <div class="upload-panel">
          <h3>Upload your reel</h3>
          <div class="upload-fields">
            <label class="small">
              Title (optional)
              <input class="w-input" [(ngModel)]="uploadTitle" placeholder="My reel" />
            </label>

            <label class="small">
              Video file <span class="required">*</span>
              <div class="file-pick">
                <label class="btn">
                  {{ uploadVideoFile ? uploadVideoFile.name : 'Choose video (MP4 / MOV / WEBM)' }}
                  <input type="file" accept="video/*,.mp4,.mov,.webm,.mkv" (change)="pickVideo($event)" style="display:none" />
                </label>
              </div>
            </label>

            <div class="small">
              Storyboard JSON (optional)
              <div class="file-pick">
                <label class="btn">
                  {{ uploadSbFile ? uploadSbFile.name : 'Choose .json file' }}
                  <input type="file" accept=".json,application/json" (change)="pickStoryboard($event)" style="display:none" />
                </label>
                <span class="muted">or paste below</span>
              </div>
              <textarea class="json sb-paste" rows="6" [ngModel]="sbPasteText()"
                        (ngModelChange)="onSbPaste($event)" aria-label="Paste storyboard JSON"
                        placeholder='{ "scenes": [ { "type": "concept_title", "duration": 5, "params": { "title": "..." } } ] }'
                        spellcheck="false"></textarea>
              @if (sbError()) {
                <div class="bad-text small">{{ sbError() }}</div>
              } @else if (parsedSceneCount()) {
                <div class="good-text small">Storyboard OK: {{ parsedSceneCount() }} scene(s)</div>
              }
              <span class="muted" style="margin-top:4px;display:block">
                Paste a storyboard or a whole template ({{ '{' }} "storyboard": …, "voice_lines": … {{ '}' }}).
                Voice lines come from the template, or are auto-extracted from each scene's text fields.
              </span>
            </div>
          </div>

          @if (uploadProgress()) {
            <div class="progress top-gap"><div [style.width.%]="uploadProgress()"></div></div>
            <div class="small muted">{{ uploadStep() }}</div>
          }

          <div class="row gap top-gap">
            <button class="btn primary" (click)="createWithVideo()"
                    [disabled]="!uploadVideoFile || busy() || !!sbError()"
                    [title]="sbError() ? 'Fix or clear the storyboard JSON first' : ''">
              Create &amp; upload
            </button>
            <button class="btn" (click)="cancelUpload()">Cancel</button>
          </div>
        </div>
      }
    </section>

    <h2>Your reels</h2>
    <div class="reels">
      @for (p of projects(); track p.id) {
        <a class="card link reel" [routerLink]="['/studio', p.id]">
          <div class="thumb-placeholder studio-thumb">{{ p.sceneCount }}<span class="small">scenes</span></div>
          <div class="reel-body">
            <div class="caption">{{ p.title }}</div>
            <div class="stats">
              <span class="pill" [class.good]="p.status === 'READY' || p.status === 'POSTED'"
                    [class.bad]="p.status === 'FAILED'">{{ statusLabel[p.status] }}</span>
              <span>{{ p.durationSec | number }}s</span>
              @if (p.accountUsername) { <span class="muted">&#64;{{ p.accountUsername }}</span> }
              <span class="muted">edited {{ p.updatedAt | date: 'd MMM, h:mm a' }}</span>
            </div>
          </div>
        </a>
      } @empty {
        <p class="muted">No reels yet. Pick a template above to start.</p>
      }
    </div>
  `,
  styles: [`
    .upload-card { border: 2px dashed var(--accent, #a855f7); }
    .upload-panel { margin-top: 1.5rem; padding: 1.25rem; background: var(--surface2, #f5f3ff); border-radius: 10px; }
    .upload-fields { display: flex; flex-direction: column; gap: 1rem; margin-top: 1rem; }
    .file-pick { display: flex; align-items: center; gap: .5rem; margin-top: .25rem; flex-wrap: wrap; }
    .required { color: #e53e3e; }
    .sb-paste { width: 100%; margin-top: .4rem; font-family: monospace; font-size: .8rem; resize: vertical; }
    h3 { margin: 0 0 .25rem; }
  `],
})
export class StudioPage implements OnInit {
  private api = inject(StudioApi);
  private router = inject(Router);
  protected templates = signal<Template[]>([]);
  protected projects = signal<ProjectSummary[]>([]);
  protected error = signal<string | null>(null);
  protected busy = signal(false);
  protected statusLabel = STATUS_LABELS;

  // upload flow
  protected showUpload = signal(false);
  protected uploadTitle = '';
  protected uploadVideoFile: File | null = null;
  protected uploadSbFile: File | null = null;
  protected sbPasteText = signal('');
  protected sbError = signal<string | null>(null);
  protected uploadProgress = signal(0);
  protected uploadStep = signal('');
  private parsedStoryboard: Storyboard | null = null;
  private templateLines: TemplateLine[] | null = null;
  protected parsedSceneCount = signal(0);

  ngOnInit() {
    this.api.templates().subscribe({ next: (t) => this.templates.set(t), error: (e) => this.error.set(errorText(e)) });
    this.api.projects().subscribe({ next: (p) => this.projects.set(p), error: (e) => this.error.set(errorText(e)) });
  }

  create(templateId?: string) {
    this.busy.set(true);
    this.api.create({ templateId }).subscribe({
      next: (d) => this.router.navigate(['/studio', d.project.id]),
      error: (e) => {
        this.busy.set(false);
        this.error.set(errorText(e));
      },
    });
  }

  pickVideo(ev: Event) {
    this.uploadVideoFile = (ev.target as HTMLInputElement).files?.[0] ?? null;
  }

  pickStoryboard(ev: Event) {
    const file = (ev.target as HTMLInputElement).files?.[0] ?? null;
    this.uploadSbFile = file;
    this.sbError.set(null);
    this.parsedStoryboard = null;
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      const text = reader.result as string;
      this.sbPasteText.set(text);
      if (!this.parseStoryboard(text)) this.uploadSbFile = null;
    };
    reader.readAsText(file);
  }

  onSbPaste(text: string) {
    this.sbPasteText.set(text);
    this.uploadSbFile = null;
    this.parseStoryboard(text);
  }

  /**
   * Accepts a bare storyboard ({scenes: [...]}) or a whole template ({storyboard, voice_lines}).
   * Sets parsedStoryboard / templateLines, or sbError. Returns true when usable.
   */
  private parseStoryboard(text: string): boolean {
    this.sbError.set(null);
    this.parsedStoryboard = null;
    this.templateLines = null;
    this.parsedSceneCount.set(0);
    if (!text.trim()) return false;
    try {
      const raw = JSON.parse(text) as Record<string, unknown>;
      const sb = (raw && typeof raw['storyboard'] === 'object' ? raw['storyboard'] : raw) as Storyboard;
      if (!sb || !Array.isArray(sb.scenes)) throw new Error('needs a "scenes" array');
      if (!sb.scenes.length) throw new Error('"scenes" is empty');
      this.parsedStoryboard = sb;
      this.parsedSceneCount.set(sb.scenes.length);
      if (Array.isArray(raw['voice_lines'])) this.templateLines = raw['voice_lines'] as TemplateLine[];
      return true;
    } catch (e) {
      this.sbError.set('Invalid storyboard JSON: ' + (e as Error).message);
      return false;
    }
  }

  cancelUpload() {
    this.showUpload.set(false);
    this.uploadVideoFile = null;
    this.uploadSbFile = null;
    this.uploadTitle = '';
    this.sbPasteText.set('');
    this.parsedStoryboard = null;
    this.templateLines = null;
    this.parsedSceneCount.set(0);
    this.sbError.set(null);
    this.uploadProgress.set(0);
  }

  createWithVideo() {
    if (!this.uploadVideoFile) return;
    const video = this.uploadVideoFile;
    const sb = this.parsedStoryboard;
    const title = this.uploadTitle.trim() || video.name.replace(/\.[^.]+$/, '');

    this.busy.set(true);
    this.error.set(null);
    this.uploadProgress.set(5);
    this.uploadStep.set('Creating project…');

    this.api.create({ title }).subscribe({
      next: (d) => {
        const projectId = d.project.id;
        this.uploadProgress.set(20);
        this.uploadStep.set('Uploading video…');

        // Step 2: upload the video
        this.api.uploadSourceVideo(projectId, video).subscribe({
          next: (detail) => {
            const duration = detail.sourceVideoDurationSec ?? 0;
            this.uploadProgress.set(70);

            if (sb) {
              // Step 3a: update storyboard
              this.uploadStep.set('Setting storyboard…');
              this.api.update(projectId, { storyboard: sb }).subscribe({
                next: () => {
                  // Step 3b: set voice lines from storyboard scenes
                  const voiceLines = this.templateLines
                    ? this.fromTemplateLines(this.templateLines)
                    : this.extractVoiceLines(sb, duration);
                  this.uploadProgress.set(85);
                  this.uploadStep.set('Mapping voice lines…');
                  this.api.saveLines(projectId, voiceLines).subscribe({
                    next: () => this.finish(projectId),
                    error: () => this.finish(projectId), // non-fatal
                  });
                },
                error: () => this.finish(projectId),
              });
            } else {
              this.finish(projectId);
            }
          },
          error: (e) => {
            this.busy.set(false);
            this.uploadProgress.set(0);
            this.error.set(errorText(e));
          },
        });
      },
      error: (e) => {
        this.busy.set(false);
        this.uploadProgress.set(0);
        this.error.set(errorText(e));
      },
    });
  }

  private finish(projectId: number) {
    this.uploadProgress.set(100);
    this.router.navigate(['/studio', projectId]);
  }

  /** Template voice lines ({scene, offset, start, end, text, caption}) → editor lines. */
  private fromTemplateLines(lines: TemplateLine[]): VoiceLine[] {
    return lines.map((l) => ({
      id: null,
      sceneIndex: l.start != null ? null : (l.scene ?? 0),
      offsetSec: l.start != null ? null : (l.offset ?? 0),
      startSec: l.start ?? null,
      endSec: l.end ?? null,
      text: l.text ?? null,
      caption: l.caption ?? null,
      source: 'TTS' as const,
    }));
  }

  /** Extract voice lines from each storyboard scene, distributed evenly across the video. */
  private extractVoiceLines(sb: Storyboard, totalDuration: number): VoiceLine[] {
    const scenes = sb.scenes ?? [];
    if (!scenes.length) return [];
    const slotSize = totalDuration / scenes.length;
    return scenes.map((scene, i) => {
      const text = this.extractText((scene as any).params ?? scene).slice(0, 500) || null;
      return {
        id: null,
        sceneIndex: null,
        offsetSec: null,
        startSec: Math.round(i * slotSize * 100) / 100,
        endSec: Math.round((i + 1) * slotSize * 100) / 100,
        text,
        caption: null,
        source: 'TTS' as const,
      };
    });
  }

  /** Recursively collect all string leaf values from an object, skipping keys that are unlikely to be spoken text. */
  private extractText(obj: unknown): string {
    const SKIP = new Set(['type', 'color', 'icon', 'image', 'url', 'href', 'src', 'style', 'class', 'id', 'duration']);
    if (typeof obj === 'string') return obj.trim();
    if (typeof obj === 'number') return String(obj);
    if (Array.isArray(obj)) return obj.map(v => this.extractText(v)).filter(Boolean).join(' · ');
    if (obj && typeof obj === 'object') {
      return Object.entries(obj as Record<string, unknown>)
        .filter(([k]) => !SKIP.has(k))
        .map(([, v]) => this.extractText(v))
        .filter(Boolean)
        .join(' · ');
    }
    return '';
  }
}
