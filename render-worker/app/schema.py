"""Storyboard schema: a reel is DATA (JSON), interpreted by the generic renderer in scenes.py.

Every scene has `type`, `duration` (seconds) and typed `params`. Times inside a scene
(keyframes, `at` values) are seconds from the start of that scene.
"""
from __future__ import annotations

from typing import Annotated, Literal, Optional, Union

from pydantic import BaseModel, ConfigDict, Field, model_validator

MAX_TOTAL_SEC = 180


class _M(BaseModel):
    model_config = ConfigDict(extra="forbid")


# ---------- scene params ----------

class InterviewHookParams(_M):
    label: str = "INTERVIEW QUESTION"
    interviewer: str = "Interviewer"
    question: str = Field(min_length=1, max_length=220)
    answer: str = Field(min_length=1, max_length=160)
    typing_cps: float = Field(22, ge=5, le=80, description="Characters typed per second")
    answer_delay: float = Field(0.9, ge=0.2, le=5, description="Seconds between end of typing and answer bubble")


class SaveCtaParams(_M):
    headline: str = "Save this reel"
    sub: Optional[str] = None
    hint: Optional[str] = Field(None, description="Small pill under the text, e.g. 'Follow for Part 2'")
    icon: Literal["bookmark", "share"] = "bookmark"
    tap_at: float = Field(1.0, ge=0, description="When the icon gets 'tapped' and fills")


class SplitBar(_M):
    left_label: str
    right_label: str
    left_pct: float = Field(ge=0, le=100)


class TollBooth(_M):
    label: str = "Rate limit"
    period: float = Field(1.6, ge=0.6, le=6, description="Seconds between cars")


class Belt(_M):
    items: list[str] = Field(default_factory=lambda: ["code", "test", "build"], max_length=8)


class ConceptTitleParams(_M):
    kicker: str = "CONCEPT"
    title: str = Field(min_length=1, max_length=90)
    subtitle: Optional[str] = Field(None, max_length=160)
    illustration: Literal["none", "split_bar", "toll_booth", "belt"] = "none"
    split: Optional[SplitBar] = None
    toll: Optional[TollBooth] = None
    belt: Optional[Belt] = None

    @model_validator(mode="after")
    def _illustration_data(self):
        if self.illustration == "split_bar" and self.split is None:
            raise ValueError("illustration 'split_bar' needs a 'split' object")
        return self


class Station(_M):
    label: str = Field(min_length=1, max_length=14)


class PipelineStep(_M):
    t: float = Field(ge=0)
    station: int = Field(ge=0)
    status: Literal["running", "pass", "fail"] = "running"
    note: Optional[str] = Field(None, max_length=80)


class PipelineStepsParams(_M):
    kicker: Optional[str] = "PIPELINE"
    title: Optional[str] = "CI/CD Pipeline"
    artifact: str = Field("v2.1", max_length=8)
    stations: list[Station] = Field(min_length=2, max_length=5)
    steps: list[PipelineStep] = Field(min_length=1)
    servers: int = Field(3, ge=1, le=5)
    deploy_at: Optional[float] = Field(None, ge=0, description="When the artifact ships to the servers (LIVE)")
    live_label: str = "LIVE"

    @model_validator(mode="after")
    def _station_refs(self):
        for i, s in enumerate(self.steps):
            if s.station >= len(self.stations):
                raise ValueError(f"steps[{i}].station={s.station} but only {len(self.stations)} stations exist")
        return self


class CanaryKey(_M):
    t: float = Field(ge=0)
    share: float = Field(ge=0, le=100, description="% of traffic going to v2")
    state: Literal["ok", "error", "rollback"] = "ok"
    note: Optional[str] = Field(None, max_length=80)


class CanarySplitParams(_M):
    kicker: Optional[str] = "DEPLOYMENT"
    title: Optional[str] = "Canary release"
    lb_label: str = "Load Balancer"
    v1_label: str = "v1"
    v2_label: str = "v2 (canary)"
    v1_servers: int = Field(4, ge=1, le=5)
    v2_servers: int = Field(2, ge=1, le=5)
    timeline: list[CanaryKey] = Field(min_length=1)


class ScaleKey(_M):
    t: float = Field(ge=0)
    cpu: float = Field(ge=0, le=100)
    servers: int = Field(ge=1, le=9)
    note: Optional[str] = Field(None, max_length=80)


class AutoscalingParams(_M):
    kicker: Optional[str] = "SCALING"
    title: Optional[str] = "Auto scaling"
    lb_label: str = "Load Balancer"
    max_servers: int = Field(6, ge=2, le=9)
    threshold: float = Field(80, ge=10, le=100, description="CPU % that triggers the alarm")
    timeline: list[ScaleKey] = Field(min_length=1)

    @model_validator(mode="after")
    def _fits(self):
        for i, k in enumerate(self.timeline):
            if k.servers > self.max_servers:
                raise ValueError(f"timeline[{i}].servers={k.servers} exceeds max_servers={self.max_servers}")
        return self


class InfoStep(_M):
    text: str = Field(min_length=1, max_length=120)
    at: Optional[float] = Field(None, ge=0)


class InfoStepsParams(_M):
    kicker: Optional[str] = None
    title: str = Field(min_length=1, max_length=70)
    steps: list[InfoStep] = Field(min_length=1, max_length=6)
    numbered: bool = True
    check: bool = True


class OutroParams(_M):
    recap_title: str = "Recap"
    points: list[str] = Field(min_length=1, max_length=5)
    next_title: Optional[str] = "Next part"
    next_text: Optional[str] = Field(None, max_length=90)
    handle: Optional[str] = None


# ---------- scenes ----------

class _SceneBase(_M):
    duration: float = Field(gt=0.5, le=60)
    camera_push: Optional[bool] = Field(None, description="Override the storyboard default for story scenes")
    name: Optional[str] = Field(None, max_length=40, description="Free label shown in the editor")


def _check_times(scene, times, what):
    for t in times:
        if t > scene.duration:
            raise ValueError(f"{what} at t={t}s is after the scene ends ({scene.duration}s)")


class InterviewHookScene(_SceneBase):
    type: Literal["interview_hook"]
    params: InterviewHookParams


class SaveCtaScene(_SceneBase):
    type: Literal["save_cta"]
    params: SaveCtaParams = SaveCtaParams()


class ConceptTitleScene(_SceneBase):
    type: Literal["concept_title"]
    params: ConceptTitleParams


class PipelineStepsScene(_SceneBase):
    type: Literal["pipeline_steps"]
    params: PipelineStepsParams

    @model_validator(mode="after")
    def _times(self):
        _check_times(self, [s.t for s in self.params.steps], "pipeline step")
        if self.params.deploy_at is not None:
            _check_times(self, [self.params.deploy_at], "deploy_at")
        return self


class CanarySplitScene(_SceneBase):
    type: Literal["canary_split"]
    params: CanarySplitParams

    @model_validator(mode="after")
    def _times(self):
        _check_times(self, [k.t for k in self.params.timeline], "canary keyframe")
        return self


class AutoscalingScene(_SceneBase):
    type: Literal["autoscaling"]
    params: AutoscalingParams

    @model_validator(mode="after")
    def _times(self):
        _check_times(self, [k.t for k in self.params.timeline], "scaling keyframe")
        return self


class InfoStepsScene(_SceneBase):
    type: Literal["info_steps"]
    params: InfoStepsParams


class OutroScene(_SceneBase):
    type: Literal["outro"]
    params: OutroParams


Scene = Annotated[
    Union[InterviewHookScene, SaveCtaScene, ConceptTitleScene, PipelineStepsScene,
          CanarySplitScene, AutoscalingScene, InfoStepsScene, OutroScene],
    Field(discriminator="type"),
]

STORY_SCENES = {"interview_hook", "concept_title", "pipeline_steps", "canary_split", "autoscaling"}


class Storyboard(_M):
    title: str = "Untitled reel"
    handle: Optional[str] = Field(None, max_length=40)
    music: bool = True
    sfx: bool = True
    music_volume: float = Field(1.0, ge=0, le=2)
    camera_push: bool = Field(True, description="Slow 1.00→1.06 push-in on story scenes")
    scenes: list[Scene] = Field(min_length=1, max_length=20)

    @model_validator(mode="after")
    def _total(self):
        total = sum(s.duration for s in self.scenes)
        if total > MAX_TOTAL_SEC:
            raise ValueError(f"Reel is {total:.1f}s long; the limit is {MAX_TOTAL_SEC}s")
        return self

    def timeline(self) -> list[tuple[float, float]]:
        """(start, duration) of every scene on the reel's global clock."""
        out, start = [], 0.0
        for s in self.scenes:
            out.append((start, s.duration))
            start += s.duration
        return out

    @property
    def total(self) -> float:
        return sum(s.duration for s in self.scenes)

    def push_enabled(self, i: int) -> bool:
        s = self.scenes[i]
        if s.camera_push is not None:
            return s.camera_push
        return self.camera_push and s.type in STORY_SCENES


def format_errors(e) -> str:
    """Pydantic ValidationError -> short readable lines like 'scenes.2.params.cpu: ...'."""
    lines = []
    for err in e.errors():
        loc = ".".join(str(p) for p in err["loc"] if p not in STORY_SCENES and p not in
                       {"save_cta", "info_steps", "outro"})
        lines.append(f"{loc or 'storyboard'}: {err['msg']}")
    return "; ".join(lines[:8])
