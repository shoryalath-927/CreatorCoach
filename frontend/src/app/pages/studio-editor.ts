import { DatePipe, DecimalPipe } from '@angular/common';
import { Component, OnDestroy, OnInit, computed, inject, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Observable } from 'rxjs';
import { Account, Api, ReelSummary, errorText } from '../api';
import {
  Job,
  ProjectDetail,
  SCENE_LABELS,
  STATUS_LABELS,
  Storyboard,
  StudioApi,
  VoiceLine,
} from '../studio-api';

interface SceneRow {
  index: number;
  type: string;
  label: string;
  start: number;
  duration: number;
}

@Component({
  selector: 'app-studio-editor',
  imports: [RouterLink, FormsModule, DatePipe, DecimalPipe],
  template: `
    <a routerLink="/studio" class="muted small">← All reels</a>

    @if (detail(); as d) {
      <header class="studio-head">
        <input class="title-input" [(ngModel)]="title" (change)="saveTitle()" aria-label="Reel title" />
        <span class="pill" [class.good]="d.project.status === 'READY' || d.project.status === 'POSTED'"
              [class.bad]="d.project.status === 'FAILED'">{{ statusLabel[d.project.status] }}</span>
        <span class="muted small">{{ total() | number: '1.0-1' }}s · {{ scenes().length }} scenes</span>
        <span class="spacer"></span>
        <button class="btn danger-btn" (click)="remove()">Delete</button>
      </header>

      @if (error()) {
        <div class="alert">{{ error() }}</div>
      }

      <div class="studio">
        <!-- ============ left: storyboard ============ -->
        <div class="studio-main">

          <!-- ============ source video upload ============ -->
          <section class="card">
            <div class="row">
              <h2>📹 Upload Your Reel</h2>
              @if (d.sourceVideoFileId) {
                <span class="pill good">Video uploaded · {{ d.sourceVideoDurationSec | number: '1.0-1' }}s</span>
              }
            </div>
            <p class="small muted">
              Upload an existing reel and write a script — voice is generated and auto-synced to the video.
              Or skip this and build from a storyboard below.
            </p>
            @if (d.sourceVideoFileId) {
              <video class="out" controls preload="metadata" [src]="sourceVideoUrl(d)"></video>
              <div class="row gap top-gap">
                <label class="file-label btn">Replace video
                  <input type="file" accept="video/*" (change)="uploadSourceVideo($event)" [disabled]="busy()" />
                </label>
              </div>
            } @else {
              <label class="file-label btn primary">
                Choose video (MP4 / MOV / WEBM)
                <input type="file" accept="video/*,.mp4,.mov,.webm,.mkv" (change)="uploadSourceVideo($event)" [disabled]="busy()" />
              </label>
            }
            @if (uploadProgress()) {
              <div class="progress top-gap"><div [style.width.%]="uploadProgress()"></div></div>
              <div class="small muted">Uploading…</div>
            }
          </section>

          <section class="card" [class.dimmed]="!!d.sourceVideoFileId">
            <div class="row">
              <h2>1 · Storyboard <span class="small muted">{{ d.sourceVideoFileId ? '(not used — video uploaded above)' : '' }}</span></h2>
              <div class="row gap">
                <button class="btn" (click)="format()" [disabled]="!!parseError() || !!d.sourceVideoFileId">Format</button>
                <button class="btn primary" (click)="saveStoryboard()" [disabled]="!dirty() || !!parseError() || busy() || !!d.sourceVideoFileId">
                  {{ dirty() ? 'Save storyboard' : 'Saved' }}
                </button>
              </div>
            </div>
            <div class="scene-list">
              @for (s of scenes(); track s.index) {
                <button class="scene-chip" [class.active]="s.index === scene()" (click)="pickScene(s.index)">
                  <b>{{ s.index + 1 }}</b> {{ s.label }}
                  <span class="muted">{{ s.start | number: '1.0-1' }}s · {{ s.duration }}s</span>
                </button>
              }
            </div>
            <textarea class="json" [ngModel]="draft()" (ngModelChange)="onDraft($event)" spellcheck="false"
                      aria-label="Storyboard JSON"></textarea>
            @if (parseError()) {
              <div class="alert small">JSON: {{ parseError() }}</div>
            }
            <p class="small muted">
              Scene types: interview_hook, save_cta, concept_title (split_bar / toll_booth / belt),
              pipeline_steps, canary_split, autoscaling, info_steps, outro. Times inside a scene
              (steps, timeline keyframes) are seconds from the start of that scene. The preview shows unsaved edits.
            </p>
          </section>

          <!-- ============ voice ============ -->
          <section class="card">
            <div class="row">
              <h2>3 · Voice</h2>
              <div class="row gap">
                <button class="btn" (click)="addLine()">Add line</button>
                <button class="btn" (click)="saveLines()" [disabled]="!linesDirty() || busy()">
                  {{ linesDirty() ? 'Save lines' : 'Lines saved' }}
                </button>
              </div>
            </div>

            <!-- sync video player -->
            @if (syncVideoUrl(d)) {
              <div class="sync-block">
                <video class="sync-video" [src]="syncVideoUrl(d)" controls preload="metadata"
                       (timeupdate)="videoTime.set($any($event.target).currentTime)"></video>
                <div class="sync-hint small">
                  <b>{{ videoTime() | number: '1.2-2' }}s</b> —
                  Pause at the moment a line should start/end, then click ⏱ to stamp it.
                </div>
              </div>
            }

            <p class="small muted">
              Write Hindi words in Devanagari and tech words in English so the AI voice pronounces both right.
              The caption is what appears on screen (Roman Hinglish works best). Each line plays from its start
              until the next line or the end of its scene, and is sped up to 1.3× at most to fit.
            </p>
            @for (l of lines(); track $index; let i = $index) {
              <div class="line" [class.warn]="warningFor(l)">
                <div class="line-head">
                  <b>{{ i + 1 }}</b>
                  <select [ngModel]="l.startSec == null ? l.sceneIndex : -1" (ngModelChange)="setLineScene(l, $event)"
                          aria-label="Scene">
                    @for (s of scenes(); track s.index) {
                      <option [ngValue]="s.index">Scene {{ s.index + 1 }} · {{ s.label }}</option>
                    }
                    <option [ngValue]="-1">Exact time</option>
                  </select>
                  @if (l.startSec == null) {
                    <label class="small">+ <input type="number" step="0.1" min="0" [(ngModel)]="l.offsetSec"
                                                  (ngModelChange)="touchLines()" /> s</label>
                  } @else {
                    <label class="small">
                      <input type="number" step="0.1" min="0" [(ngModel)]="l.startSec"
                             (ngModelChange)="touchLines()" style="width:5rem" /> –
                      <input type="number" step="0.1" min="0" [(ngModel)]="l.endSec"
                             (ngModelChange)="touchLines()" style="width:5rem" /> s
                    </label>
                  }
                  @if (syncVideoUrl(d)) {
                    <button class="btn small-btn stamp-btn" (click)="stampStart(l)"
                            title="Set start to current video time ({{ videoTime() | number: '1.2-2' }}s)">
                      ⏱ start
                    </button>
                    <button class="btn small-btn stamp-btn" (click)="stampEnd(l)"
                            title="Set end to current video time ({{ videoTime() | number: '1.2-2' }}s)">
                      ⏱ end
                    </button>
                  }
                  <span class="spacer"></span>
                  @if (fitFor(l); as f) {
                    <span class="small muted" title="Slot and speed used in the last voice render">
                      {{ f.start | number: '1.1-1' }}–{{ f.slot_end | number: '1.1-1' }}s
                      @if (f.tempo > 1.001) { · {{ f.tempo | number: '1.2-2' }}× }
                    </span>
                  }
                  <button class="icon-btn" (click)="removeLine(i)" aria-label="Remove line">✕</button>
                </div>
                @if (l.source === 'UPLOAD') {
                  <div class="upload-row small">
                    <span class="pill good">Own voice</span> {{ l.uploadName }}
                    @if (l.uploadDurationSec) { ({{ l.uploadDurationSec | number: '1.1-1' }}s) }
                    <button class="btn small-btn" (click)="useTts(l)">Use AI voice instead</button>
                  </div>
                } @else {
                  <textarea class="line-text" rows="2" [(ngModel)]="l.text" (ngModelChange)="touchLines()"
                            placeholder="Spoken text, e.g. पहले commit, फिर automatic tests…"></textarea>
                }
                <input class="line-caption" [(ngModel)]="l.caption" (ngModelChange)="touchLines()"
                       placeholder="On-screen caption (optional, defaults to the spoken text)" />
                <div class="small muted">
                  @if (l.id) {
                    <label class="file-label">Upload own voice (WAV/MP3/M4A)
                      <input type="file" accept="audio/*" (change)="upload(l, $event)" />
                    </label>
                  } @else {
                    Save lines to upload your own recording for this line.
                  }
                </div>
                @if (warningFor(l); as w) {
                  <div class="small bad-text">{{ w }}</div>
                }
              </div>
            } @empty {
              <p class="muted">No voice lines yet.</p>
            }

            <div class="voice-opts">
              <label class="small">AI speaker <input [(ngModel)]="speaker" placeholder="shubh" class="w-input" /></label>
              <label class="small">Pace <input type="number" step="0.05" min="0.5" max="2" [(ngModel)]="pace"
                                               placeholder="1.0" /></label>
              <label class="small check-label"><input type="checkbox" [(ngModel)]="captions" /> Word-by-word captions</label>
            </div>
            <div class="row gap top-gap">
              <button class="btn primary" (click)="generateVoice()"
                      [disabled]="busy() || (!d.sourceVideoFileId && (!renderDone() || d.renderStale)) || active(d.latestVoice) || !lines().length">
                {{ active(d.latestVoice) ? 'Adding voice…' : 'Generate voice' }}
              </button>
              @if (!d.sourceVideoFileId && !renderDone()) {
                <span class="small muted">Upload a video above, or render the storyboard first.</span>
              } @else if (!d.sourceVideoFileId && d.renderStale) {
                <span class="small muted">Storyboard changed: render again first.</span>
              }
            </div>
            @if (d.latestVoice; as v) {
              @if (active(v)) {
                <div class="progress top-gap"><div [style.width.%]="v.progress"></div></div>
              } @else if (v.status === 'FAILED') {
                <div class="alert small">Voice failed: {{ v.error }}</div>
              }
            }
          </section>
        </div>

        <!-- ============ right: preview, render, output ============ -->
        <aside class="studio-side">
          <section class="card">
            <h2>2 · Preview</h2>
            <div class="phone" [class.safe]="showSafe">
              @if (previewUrl()) {
                <img [src]="previewUrl()" alt="Preview frame" />
              }
              @if (showSafe) {
                <div class="zone captions-zone">captions</div>
                <div class="zone ui-zone">Instagram UI</div>
              }
              @if (previewBusy()) { <div class="phone-busy">…</div> }
            </div>
            @if (previewError()) {
              <div class="alert small">{{ previewError() }}</div>
            }
            @if (scenes()[scene()]; as s) {
              <label class="small slider">
                Scene {{ s.index + 1 }} at {{ t() | number: '1.1-1' }}s
                <input type="range" min="0" [max]="s.duration - 0.05" step="0.05" [ngModel]="t()"
                       (ngModelChange)="setT($event)" />
              </label>
            }
            <label class="small check-label"><input type="checkbox" [(ngModel)]="showSafe" /> Show Instagram UI zone</label>
          </section>

          <section class="card">
            <h2>Video</h2>
            <button class="btn primary" (click)="render()" [disabled]="busy() || !!parseError() || active(d.latestRender)">
              {{ active(d.latestRender) ? 'Rendering…' : dirty() ? 'Save & render' : d.latestRender ? 'Render again' : 'Render video' }}
            </button>
            @if (d.latestRender; as r) {
              @if (active(r)) {
                <div class="progress top-gap"><div [style.width.%]="r.progress"></div></div>
                <div class="small muted">{{ r.progress }}% · 1080×1920, 30 fps</div>
              } @else if (r.status === 'FAILED') {
                <div class="alert small">Render failed: {{ r.error }}</div>
              } @else if (r.status === 'DONE') {
                @if (d.renderStale) {
                  <div class="small muted top-gap">This video is from an older storyboard.</div>
                }
                @if (!d.latestVoice || d.latestVoice.status !== 'DONE') {
                  <video class="out" controls preload="metadata" [src]="api.fileUrl(r.id)"></video>
                  <div class="small muted">Music + sound effects, no voice yet.
                    @if (r.result?.scenes_cached) { {{ r.result?.scenes_cached }} unchanged scene(s) reused. }
                  </div>
                }
              }
            }
          </section>

          @if (d.latestVoice?.status === 'DONE') {
            <section class="card">
              <h2>4 · Final reel</h2>
              <video class="out" controls preload="metadata" [src]="api.fileUrl(d.latestVoice!.id)"></video>
              <a class="btn primary top-gap" [href]="api.fileUrl(d.latestVoice!.id, { download: true })">Download MP4</a>
              @if (d.latestVoice!.warnings.length) {
                <div class="small bad-text top-gap">{{ d.latestVoice!.warnings.length }} line(s) overflow their slot; see the voice section.</div>
              }
            </section>
          }

          <section class="card">
            <h2>5 · After posting</h2>
            @if (d.linkedReel; as lr) {
              <p class="small">
                Linked to <a [routerLink]="['/reels', lr.id]">{{ lr.caption || 'your reel' }}</a>
                ({{ lr.postedAt | date: 'd MMM' }}). The coach tracks it like any other reel.
              </p>
              <button class="btn" (click)="unlink()">Unlink</button>
            } @else if (!accounts().length) {
              <p class="small muted">Connect an Instagram account on the home page, then link the posted reel here.</p>
            } @else {
              <p class="small muted">Posted it? Sync your account, then pick the reel so Creator Coach analyses it.</p>
              <label class="small">Account
                <select [ngModel]="linkAccount()" (ngModelChange)="pickLinkAccount($event)" class="w-input">
                  @for (a of accounts(); track a.id) { <option [ngValue]="a.id">&#64;{{ a.username }}</option> }
                </select>
              </label>
              <select class="reel-select top-gap" [(ngModel)]="linkReel" aria-label="Posted reel">
                <option [ngValue]="null">Choose the posted reel…</option>
                @for (r of linkReels(); track r.id) {
                  <option [ngValue]="r.id">{{ r.postedAt | date: 'd MMM' }} · {{ (r.caption || '(no caption)').slice(0, 50) }}</option>
                }
              </select>
              <button class="btn top-gap" (click)="link()" [disabled]="!linkReel">Link reel</button>
            }
          </section>
        </aside>
      </div>
    } @else if (error()) {
      <div class="alert">{{ error() }}</div>
    } @else {
      <p class="muted">Loading…</p>
    }
  `,
})
export class StudioEditorPage implements OnInit, OnDestroy {
  id = input.required<string>();

  protected api = inject(StudioApi);
  private coach = inject(Api);
  private router = inject(Router);

  protected detail = signal<ProjectDetail | null>(null);
  protected error = signal<string | null>(null);
  protected busy = signal(false);
  protected statusLabel = STATUS_LABELS;
  protected title = '';

  // storyboard draft (text) and what's saved
  protected draft = signal('');
  private saved = signal('');
  protected dirty = computed(() => this.draft() !== this.saved());
  private parsed = computed<{ sb: Storyboard | null; error: string | null }>(() => {
    try {
      const sb = JSON.parse(this.draft()) as Storyboard;
      if (!sb || !Array.isArray(sb.scenes)) return { sb: null, error: 'needs a "scenes" array' };
      return { sb, error: null };
    } catch (e) {
      return { sb: null, error: (e as Error).message };
    }
  });
  protected parseError = computed(() => this.parsed().error);
  protected scenes = computed<SceneRow[]>(() => {
    const sb = this.parsed().sb ?? this.detail()?.storyboard;
    let start = 0;
    return (sb?.scenes ?? []).map((s, index) => {
      const row = { index, type: s.type, label: s.name || SCENE_LABELS[s.type] || s.type, start, duration: Number(s.duration) || 0 };
      start += row.duration;
      return row;
    });
  });
  protected total = computed(() => this.scenes().reduce((a, s) => a + s.duration, 0));

  // preview
  protected scene = signal(0);
  protected t = signal(1.5);
  protected previewUrl = signal<string | null>(null);
  protected previewError = signal<string | null>(null);
  protected previewBusy = signal(false);
  protected showSafe = true;
  private previewTimer: ReturnType<typeof setTimeout> | undefined;

  // source video
  protected uploadProgress = signal<number>(0);
  protected videoTime = signal<number>(0);

  // voice
  protected lines = signal<VoiceLine[]>([]);
  protected linesDirty = signal(false);
  protected speaker = '';
  protected pace: number | null = null;
  protected captions = true;

  // link
  protected accounts = signal<Account[]>([]);
  protected linkAccount = signal<number | null>(null);
  protected linkReels = signal<ReelSummary[]>([]);
  protected linkReel: number | null = null;

  private pollTimer: ReturnType<typeof setTimeout> | undefined;

  private get projectId() {
    return Number(this.id());
  }

  protected renderDone = computed(() => this.detail()?.latestRender?.status === 'DONE');

  ngOnInit() {
    this.api.project(this.projectId).subscribe({
      next: (d) => {
        this.apply(d, true);
        this.requestPreview();
      },
      error: (e) => this.error.set(errorText(e)),
    });
    this.coach.accounts().subscribe({
      next: (a) => {
        this.accounts.set(a);
        const pick = this.detail()?.project.accountId ?? a[0]?.id ?? null;
        if (pick) this.pickLinkAccount(pick);
      },
    });
  }

  ngOnDestroy() {
    clearTimeout(this.pollTimer);
    clearTimeout(this.previewTimer);
    const url = this.previewUrl();
    if (url) URL.revokeObjectURL(url);
  }

  /** full=true also resets the editable drafts (first load, after saving). */
  private apply(d: ProjectDetail, full: boolean) {
    this.detail.set(d);
    if (full) {
      const text = JSON.stringify(d.storyboard, null, 2);
      this.draft.set(text);
      this.saved.set(text);
      this.title = d.project.title;
      this.lines.set(d.lines.map((l) => ({ ...l })));
      this.linesDirty.set(false);
      this.speaker = d.voiceSpeaker ?? '';
      this.pace = d.voicePace;
      this.captions = d.captionsEnabled;
    }
    this.schedulePoll();
  }

  protected active(j: Job | null | undefined) {
    return !!j && (j.status === 'QUEUED' || j.status === 'RUNNING');
  }

  private schedulePoll() {
    clearTimeout(this.pollTimer);
    const d = this.detail();
    if (!d || !(this.active(d.latestRender) || this.active(d.latestVoice))) return;
    this.pollTimer = setTimeout(() => {
      this.api.project(this.projectId).subscribe({
        next: (fresh) => this.apply(fresh, false),
        error: () => this.schedulePoll(),
      });
    }, 1500);
  }

  // ---------------- source video

  protected sourceVideoUrl(d: { sourceVideoFileId: string | null }): string {
    return d.sourceVideoFileId ? `/api/studio/files/${d.sourceVideoFileId}` : '';
  }

  /** URL of the best video to use for voice sync scrubbing. */
  protected syncVideoUrl(d: ProjectDetail): string {
    if (d.sourceVideoFileId) return `/api/studio/files/${d.sourceVideoFileId}`;
    const v = d.latestVoice?.status === 'DONE' ? d.latestVoice : d.latestRender?.status === 'DONE' ? d.latestRender : null;
    return v ? `/api/studio/jobs/${v.id}/file` : '';
  }

  stampStart(l: VoiceLine) {
    l.startSec = Math.round(this.videoTime() * 10) / 10;
    l.sceneIndex = null;
    l.offsetSec = null;
    if (l.endSec !== null && l.endSec !== undefined && l.endSec <= l.startSec!) {
      l.endSec = Math.round((l.startSec! + 3) * 10) / 10;
    }
    this.lines.update((ls) => [...ls]);
    this.touchLines();
  }

  stampEnd(l: VoiceLine) {
    const t = Math.round(this.videoTime() * 10) / 10;
    l.endSec = t;
    l.sceneIndex = null;
    l.offsetSec = null;
    if (l.startSec === null || l.startSec === undefined || l.startSec >= t) {
      l.startSec = Math.max(0, Math.round((t - 3) * 10) / 10);
    }
    this.lines.update((ls) => [...ls]);
    this.touchLines();
  }

  uploadSourceVideo(ev: Event) {
    const input = ev.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file) return;
    this.uploadProgress.set(1);
    this.busy.set(true);
    this.error.set(null);
    this.api.uploadSourceVideo(this.projectId, file).subscribe({
      next: (d) => {
        this.apply(d, true);
        this.uploadProgress.set(0);
        this.busy.set(false);
        input.value = '';
        // Auto-add voice lines if none exist
        if (this.lines().length === 0 && d.sourceVideoDurationSec) {
          this.lines.update(() => [
            { id: null, sceneIndex: null, offsetSec: null, startSec: 0, endSec: d.sourceVideoDurationSec!, text: '', caption: '', source: 'TTS' },
          ]);
          this.linesDirty.set(true);
        }
      },
      error: (e) => {
        this.uploadProgress.set(0);
        this.busy.set(false);
        this.error.set(errorText(e));
        input.value = '';
      },
    });
  }

  // ---------------- storyboard

  onDraft(text: string) {
    this.draft.set(text);
    this.requestPreview();
  }

  format() {
    const sb = this.parsed().sb;
    if (sb) this.draft.set(JSON.stringify(sb, null, 2));
  }

  saveTitle() {
    if (!this.title.trim()) return;
    this.api.update(this.projectId, { title: this.title }).subscribe({
      next: (d) => this.detail.set(d),
      error: (e) => this.error.set(errorText(e)),
    });
  }

  saveStoryboard() {
    const sb = this.parsed().sb;
    if (!sb) return;
    this.run(this.api.update(this.projectId, { storyboard: sb }), (d) => {
      const text = JSON.stringify(d.storyboard, null, 2);
      this.saved.set(text);
      this.draft.set(text);
      this.detail.set(d);
    });
  }

  pickScene(i: number) {
    this.scene.set(i);
    this.t.set(Math.min(this.t(), Math.max(0, (this.scenes()[i]?.duration ?? 1) - 0.05)));
    this.requestPreview();
  }

  setT(v: number) {
    this.t.set(Number(v));
    this.requestPreview();
  }

  private requestPreview() {
    clearTimeout(this.previewTimer);
    this.previewTimer = setTimeout(() => this.loadPreview(), 180);
  }

  private loadPreview() {
    const sb = this.parsed().sb;
    if (!sb) return;
    const n = sb.scenes.length;
    if (this.scene() >= n) this.scene.set(Math.max(0, n - 1));
    this.previewBusy.set(true);
    this.api.preview(this.projectId, this.scene(), this.t(), sb).subscribe({
      next: (blob) => {
        const old = this.previewUrl();
        this.previewUrl.set(URL.createObjectURL(blob));
        if (old) URL.revokeObjectURL(old);
        this.previewError.set(null);
        this.previewBusy.set(false);
      },
      error: async (e) => {
        this.previewBusy.set(false);
        // blob responses carry the JSON error as a Blob
        let msg = errorText(e);
        if (e?.error instanceof Blob) {
          try {
            msg = JSON.parse(await e.error.text()).error ?? msg;
          } catch {
            /* keep generic message */
          }
        }
        this.previewError.set(msg);
      },
    });
  }

  // ---------------- render

  render() {
    const start = () => this.run(this.api.render(this.projectId), () => this.reload());
    if (this.dirty()) {
      const sb = this.parsed().sb;
      if (!sb) return;
      this.busy.set(true);
      this.api.update(this.projectId, { storyboard: sb }).subscribe({
        next: (d) => {
          const text = JSON.stringify(d.storyboard, null, 2);
          this.saved.set(text);
          this.draft.set(text);
          this.detail.set(d);
          this.busy.set(false);
          start();
        },
        error: (e) => {
          this.busy.set(false);
          this.error.set(errorText(e));
        },
      });
    } else {
      start();
    }
  }

  // ---------------- voice lines

  touchLines() {
    this.linesDirty.set(true);
  }

  addLine() {
    const last = this.lines().at(-1);
    this.lines.update((ls) => [
      ...ls,
      { id: null, sceneIndex: last?.sceneIndex ?? 0, offsetSec: 0.3, startSec: null, endSec: null, text: '', caption: '', source: 'TTS' },
    ]);
    this.touchLines();
  }

  removeLine(i: number) {
    this.lines.update((ls) => ls.filter((_, k) => k !== i));
    this.touchLines();
  }

  setLineScene(l: VoiceLine, v: number) {
    if (v === -1) {
      const s = this.scenes()[l.sceneIndex ?? 0];
      l.startSec = s ? +(s.start + (l.offsetSec ?? 0)).toFixed(2) : 0;
      l.sceneIndex = null;
    } else {
      l.sceneIndex = v;
      l.startSec = null;
      l.offsetSec = l.offsetSec ?? 0.3;
    }
    this.lines.update((ls) => [...ls]);
    this.touchLines();
  }

  useTts(l: VoiceLine) {
    l.source = 'TTS';
    this.lines.update((ls) => [...ls]);
    this.touchLines();
  }

  saveLines() {
    this.run(this.api.saveLines(this.projectId, this.lines()), (saved) => {
      this.lines.set(saved.map((l) => ({ ...l })));
      this.linesDirty.set(false);
    });
  }

  upload(l: VoiceLine, ev: Event) {
    const input = ev.target as HTMLInputElement;
    const file = input.files?.[0];
    if (!file || !l.id) return;
    const after = () => {
      this.run(this.api.uploadLine(this.projectId, l.id!, file), (updated) => {
        this.lines.update((ls) => ls.map((x) => (x.id === updated.id ? { ...updated } : x)));
        input.value = '';
      });
    };
    // unsaved edits to other lines would be lost on reload; save them first
    if (this.linesDirty()) {
      this.api.saveLines(this.projectId, this.lines()).subscribe({
        next: (saved) => {
          this.lines.set(saved.map((x) => ({ ...x })));
          this.linesDirty.set(false);
          after();
        },
        error: (e) => this.error.set(errorText(e)),
      });
    } else {
      after();
    }
  }

  generateVoice() {
    const go = () =>
      this.run(
        this.api.voice(this.projectId, { captions: this.captions, speaker: this.speaker || undefined, pace: this.pace || null }),
        () => this.reload(),
      );
    if (this.linesDirty()) {
      this.busy.set(true);
      this.api.saveLines(this.projectId, this.lines()).subscribe({
        next: (saved) => {
          this.lines.set(saved.map((l) => ({ ...l })));
          this.linesDirty.set(false);
          this.busy.set(false);
          go();
        },
        error: (e) => {
          this.busy.set(false);
          this.error.set(errorText(e));
        },
      });
    } else {
      go();
    }
  }

  /** Slot/speed from the last voice render, matched by line id so edits never shift it onto another line. */
  protected fitFor(l: VoiceLine) {
    if (!l.id) return null;
    return this.detail()?.latestVoice?.result?.lines?.find((f) => f.line_id === l.id) ?? null;
  }

  protected warningFor(l: VoiceLine) {
    const v = this.detail()?.latestVoice;
    if (!l.id || !v || v.status !== 'DONE') return null;
    return v.warnings.find((w) => w.line_id === l.id)?.message ?? null;
  }

  // ---------------- link

  pickLinkAccount(id: number) {
    this.linkAccount.set(id);
    this.linkReel = null;
    this.coach.reels(id).subscribe({ next: (r) => this.linkReels.set(r), error: () => this.linkReels.set([]) });
  }

  link() {
    if (!this.linkReel) return;
    this.run(this.api.link(this.projectId, this.linkReel), (d) => this.detail.set(d));
  }

  unlink() {
    this.run(this.api.unlink(this.projectId), (d) => this.detail.set(d));
  }

  remove() {
    if (!confirm('Delete this reel project? Rendered files stay on the worker until cleaned up.')) return;
    this.run(this.api.remove(this.projectId), () => this.router.navigate(['/studio']));
  }

  // ---------------- helpers

  private reload() {
    this.api.project(this.projectId).subscribe({ next: (d) => this.apply(d, false) });
  }

  private run<T>(req: Observable<T>, done: (v: T) => void) {
    this.busy.set(true);
    this.error.set(null);
    req.subscribe({
      next: (v) => {
        this.busy.set(false);
        done(v);
      },
      error: (e) => {
        this.busy.set(false);
        this.error.set(errorText(e));
      },
    });
  }
}
