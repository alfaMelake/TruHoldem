import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { BehaviorSubject } from 'rxjs';
import { AppComponent } from './app.component';
import { SoundService, SoundSettings } from './services/sound.service';

describe('AppComponent', () => {
  let component: AppComponent;
  let fixture: ComponentFixture<AppComponent>;
  let soundServiceMock: Partial<SoundService>;
  let settingsSubject: BehaviorSubject<SoundSettings>;

  const createMockSoundSettings = (overrides: Partial<SoundSettings> = {}): SoundSettings => ({
    enabled: overrides.enabled ?? true,
    volume: overrides.volume ?? 0.5,
    effects: overrides.effects ?? {
      cardDeal: true,
      cardFlip: true,
      chips: true,
      check: true,
      fold: true,
      allIn: true,
      win: true,
      lose: true,
      turn: true,
      timer: true,
      click: true
    }
  });

  beforeEach(async () => {
    settingsSubject = new BehaviorSubject<SoundSettings>(createMockSoundSettings());

    soundServiceMock = {
      settings$: settingsSubject.asObservable(),
      toggleSound: jest.fn(),
      playClick: jest.fn()
    };

    await TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [
        provideRouter([]),
        { provide: SoundService, useValue: soundServiceMock }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(AppComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  afterEach(() => {
    fixture.destroy();
    settingsSubject.complete();
  });

  describe('Initialization', () => {
    it('should create the app', () => {
      expect(component).toBeTruthy();
    });

    it('should have title "TruHoldem"', () => {
      expect(component.title).toBe('TruHoldem');
    });

    it('should start with sound enabled', () => {
      expect(component.soundEnabled).toBe(true);
    });
  });

  describe('Sound Service Subscription', () => {
    it('should update soundEnabled when sound settings change', fakeAsync(() => {
      settingsSubject.next(createMockSoundSettings({ enabled: false }));
      tick();

      expect(component.soundEnabled).toBe(false);
    }));

    it('should track sound enabled state', fakeAsync(() => {
      settingsSubject.next(createMockSoundSettings({ enabled: true, volume: 1 }));
      tick();
      expect(component.soundEnabled).toBe(true);

      settingsSubject.next(createMockSoundSettings({ enabled: false, volume: 0 }));
      tick();
      expect(component.soundEnabled).toBe(false);
    }));

    it('should stop tracking settings once destroyed', fakeAsync(() => {
      fixture.destroy();

      settingsSubject.next(createMockSoundSettings({ enabled: false }));
      tick();

      expect(component.soundEnabled).toBe(true);
    }));
  });

  describe('toggleSound', () => {
    it('should call soundService.toggleSound', () => {
      component.toggleSound();
      expect(soundServiceMock.toggleSound).toHaveBeenCalled();
    });

    it('should play click sound', () => {
      component.toggleSound();
      expect(soundServiceMock.playClick).toHaveBeenCalled();
    });

    it('should call toggle and click in order', () => {
      const callOrder: string[] = [];
      (soundServiceMock.toggleSound as jest.Mock).mockImplementation(() => {
        callOrder.push('toggle');
      });
      (soundServiceMock.playClick as jest.Mock).mockImplementation(() => {
        callOrder.push('click');
      });

      component.toggleSound();

      expect(callOrder).toEqual(['toggle', 'click']);
    });
  });
});
