import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';

export type ProjectStatus = 'DRAFT' | 'RENDERING' | 'RENDERED' | 'VOICING' | 'READY' | 'FAILED' | 'POSTED';
export type JobStatus = 'QUEUED' | 'RUNNING' | 'DONE' | 'FAILED';

export interface Template {
  id: string;
  title: string;
  description: string | null;
}

export interface ProjectSummary {
  id: number;
  title: string;
  status: ProjectStatus;
  accountId: number | null;
  accountUsername: string | null;
  linkedReelId: number | null;
  durationSec: number;
  sceneCount: number;
  templateId: string | null;
  updatedAt: string;
}

export interface LineFit {
  line: number;
  line_id: number | null;
  start: number;
  slot_end: number;
  duration: number;
  tempo: number;
  overflow_sec: number;
}

export interface JobWarning {
  line: number;
  line_id: number | null;
  overflow_sec: number;
  message: string;
}

export interface Job {
  id: number;
  type: 'RENDER' | 'VOICE';
  status: JobStatus;
  progress: number;
  error: string | null;
  warnings: JobWarning[];
  result: { duration?: number; lines?: LineFit[]; scenes_cached?: number; scenes_rendered?: number } | null;
  createdAt: string;
  finishedAt: string | null;
}

export interface VoiceLine {
  id: number | null;
  position?: number;
  sceneIndex: number | null;
  offsetSec: number | null;
  startSec: number | null;
  endSec: number | null;
  text: string | null;
  caption: string | null;
  source: 'TTS' | 'UPLOAD';
  uploadName?: string | null;
  uploadDurationSec?: number | null;
}

export interface LinkedReel {
  id: number;
  accountId: number;
  caption: string | null;
  permalink: string | null;
  thumbnailUrl: string | null;
  postedAt: string;
  durationSec: number | null;
}

export interface Scene {
  type: string;
  duration: number;
  name?: string;
  [k: string]: unknown;
}

export interface Storyboard {
  title?: string;
  scenes: Scene[];
  [k: string]: unknown;
}

export interface ProjectDetail {
  project: ProjectSummary;
  storyboard: Storyboard;
  lines: VoiceLine[];
  latestRender: Job | null;
  latestVoice: Job | null;
  renderStale: boolean;
  captionsEnabled: boolean;
  voiceSpeaker: string | null;
  voicePace: number | null;
  linkedReel: LinkedReel | null;
  sourceVideoFileId: string | null;
  sourceVideoDurationSec: number | null;
}

export interface ProjectPatch {
  title?: string;
  storyboard?: Storyboard;
  accountId?: number;
  clearAccount?: boolean;
  captionsEnabled?: boolean;
  voiceSpeaker?: string;
  voicePace?: number | null;
}

/** Reel Studio endpoints (Spring Boot proxies the Python render worker). */
@Injectable({ providedIn: 'root' })
export class StudioApi {
  private http = inject(HttpClient);
  private base = '/api/studio';

  templates() {
    return this.http.get<Template[]>(`${this.base}/templates`);
  }
  projects(filter: { accountId?: number; reelId?: number } = {}) {
    const params: Record<string, string> = {};
    if (filter.accountId) params['accountId'] = String(filter.accountId);
    if (filter.reelId) params['reelId'] = String(filter.reelId);
    return this.http.get<ProjectSummary[]>(`${this.base}/projects`, { params });
  }
  create(body: { templateId?: string; title?: string; accountId?: number }) {
    return this.http.post<ProjectDetail>(`${this.base}/projects`, body);
  }
  project(id: number) {
    return this.http.get<ProjectDetail>(`${this.base}/projects/${id}`);
  }
  update(id: number, patch: ProjectPatch) {
    return this.http.patch<ProjectDetail>(`${this.base}/projects/${id}`, patch);
  }
  remove(id: number) {
    return this.http.delete<void>(`${this.base}/projects/${id}`);
  }
  preview(id: number, scene: number, t: number, storyboard?: Storyboard) {
    return this.http.post(`${this.base}/projects/${id}/preview`, { scene, t, storyboard }, { responseType: 'blob' });
  }
  render(id: number) {
    return this.http.post<Job>(`${this.base}/projects/${id}/render`, {});
  }
  saveLines(id: number, lines: VoiceLine[]) {
    return this.http.put<VoiceLine[]>(`${this.base}/projects/${id}/voice-lines`, lines);
  }
  uploadLine(id: number, lineId: number, file: File) {
    const form = new FormData();
    form.append('file', file, file.name);
    return this.http.post<VoiceLine>(`${this.base}/projects/${id}/voice-lines/${lineId}/upload`, form);
  }
  uploadSourceVideo(id: number, file: File) {
    const form = new FormData();
    form.append('file', file, file.name);
    return this.http.post<ProjectDetail>(`${this.base}/projects/${id}/source-video`, form);
  }
  voice(id: number, body: { captions: boolean; speaker?: string; pace?: number | null }) {
    return this.http.post<Job>(`${this.base}/projects/${id}/voice`, body);
  }
  link(id: number, reelId: number) {
    return this.http.post<ProjectDetail>(`${this.base}/projects/${id}/link`, { reelId });
  }
  unlink(id: number) {
    return this.http.delete<ProjectDetail>(`${this.base}/projects/${id}/link`);
  }
  fileUrl(jobId: number, opts: { kind?: string; download?: boolean } = {}) {
    const q = new URLSearchParams();
    if (opts.kind) q.set('kind', opts.kind);
    if (opts.download) q.set('download', 'true');
    const qs = q.toString();
    return `${this.base}/jobs/${jobId}/file${qs ? '?' + qs : ''}`;
  }
}

export const SCENE_LABELS: Record<string, string> = {
  interview_hook: 'Interview hook',
  save_cta: 'Save CTA',
  concept_title: 'Concept title',
  pipeline_steps: 'Pipeline',
  canary_split: 'Canary split',
  autoscaling: 'Autoscaling',
  info_steps: 'Info steps',
  outro: 'Outro',
};

export const STATUS_LABELS: Record<ProjectStatus, string> = {
  DRAFT: 'Draft',
  RENDERING: 'Rendering…',
  RENDERED: 'Video ready',
  VOICING: 'Adding voice…',
  READY: 'Ready to post',
  FAILED: 'Failed',
  POSTED: 'Posted',
};
