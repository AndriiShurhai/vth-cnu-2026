import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { renderRosterUI, transferCaptain, prewarmCloudServices, isValidMatchResult, resolveHalUrl } from './main.js';

describe('HATEOAS UI Contract Tests (ua.cdu.edu.fotius.fspm.valorant)', () => {
    beforeEach(() => {
        document.body.innerHTML = `
            <div id="auth-box"></div>
            <div id="user-select"></div>
            <div id="roster-header"></div>
            <div id="agents-grid"></div>
            <div id="hateoas-actions"></div>
        `;
    });

    it('GIVEN Roster response WITH _links.lock_in THEN renders Lock In button in DOM', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: { lock_in: { href: "/api/v1/rosters/r-101/lock", method: "POST" } }
        };
        renderRosterUI(mockRoster);
        const lockBtn = document.getElementById('lock-btn');
        expect(lockBtn).not.toBeNull();
        expect(lockBtn.textContent).toBe('LOCK IN ROSTER');
    });

    it("GIVEN null roster with reason 'unauthenticated' THEN shows Not Logged In prompt and pulses auth-box", () => {
        renderRosterUI(null, 'unauthenticated');
        const header = document.getElementById('roster-header');
        expect(header.textContent).toMatch(/Not Logged In/i);
        const gotoBtn = document.getElementById('goto-login-btn');
        expect(gotoBtn).not.toBeNull();
        expect(document.getElementById('auth-box').className).toMatch(/animate-pulse/);
    });

    it("GIVEN null roster with reason 'error' THEN clears any pulse and shows no login prompt", () => {
        renderRosterUI(null, 'error');
        const header = document.getElementById('roster-header');
        expect(header.innerHTML).toBe('');
        expect(document.getElementById('auth-box').className).not.toMatch(/animate-pulse/);
    });

    it('GIVEN authenticated roster THEN clears auth-box pulse left over from a prior prompt', () => {
        renderRosterUI(null, 'unauthenticated');
        expect(document.getElementById('auth-box').className).toMatch(/animate-pulse/);
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: {}
        };
        renderRosterUI(mockRoster);
        expect(document.getElementById('auth-box').className).not.toMatch(/animate-pulse/);
    });

    it('GIVEN ARCHIVED roster THEN renders UNARCHIVE ROSTER button', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "ARCHIVED", members: [],
            _links: { unarchive: { href: "/api/v1/rosters/r-101/unarchive", method: "POST" } }
        };
        renderRosterUI(mockRoster);
        const unarchiveBtn = Array.from(document.querySelectorAll('button')).find(b => b.textContent === 'UNARCHIVE ROSTER');
        expect(unarchiveBtn).not.toBeNull();
        expect(unarchiveBtn.className).toContain('bg-blue-600');
    });

    it('GIVEN DRAFT roster THEN does NOT render UNARCHIVE ROSTER button', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: {}
        };
        renderRosterUI(mockRoster);
        const unarchiveBtn = Array.from(document.querySelectorAll('button')).find(b => b.textContent === 'UNARCHIVE ROSTER');
        expect(unarchiveBtn).toBeUndefined();
    });

    it('GIVEN empty DRAFT roster (members: []) THEN renders 5 EMPTY slot placeholders', () => {
        const mockRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT", members: [],
            _links: { self: { href: "/api/v1/rosters/r-101", method: "GET" } }
        };
        renderRosterUI(mockRoster);
        const grid = document.getElementById('agents-grid');
        expect(grid.innerHTML).toContain('SLOT #1 EMPTY');
        expect(grid.innerHTML).toContain('SLOT #5 EMPTY');
    });

    it('GIVEN roster response with MISSING members field (malformed) THEN does not crash and renders empty slots', () => {
        const malformedRoster = {
            id: "r-101", mapName: "Ascent", status: "DRAFT",
            _links: { self: { href: "/api/v1/rosters/r-101", method: "GET" } }
        };
        expect(() => renderRosterUI(malformedRoster)).not.toThrow();
        expect(document.getElementById('agents-grid').innerHTML).toContain('SLOT #1 EMPTY');
    });
});

describe('Match submission result validation (no false success card)', () => {
    it('GIVEN a well-formed result THEN it is valid', () => {
        expect(isValidMatchResult({ matchId: 'm-1', deltaRR: 17, tierStatus: 'MAINTAINED' })).toBe(true);
    });

    it('GIVEN negative deltaRR THEN still valid', () => {
        expect(isValidMatchResult({ deltaRR: -12, tierStatus: 'DEMOTE' })).toBe(true);
    });

    it('GIVEN error body (no deltaRR/tierStatus) THEN invalid -> must NOT render green', () => {
        const errorBody = { _embedded: { errors: [{ message: 'Roster must be LOCKED' }] } };
        expect(isValidMatchResult(errorBody)).toBe(false);
    });

    it('GIVEN deltaRR missing or non-numeric THEN invalid', () => {
        expect(isValidMatchResult({ tierStatus: 'MAINTAINED' })).toBe(false);
        expect(isValidMatchResult({ deltaRR: 'not-a-number', tierStatus: 'MAINTAINED' })).toBe(false);
        expect(isValidMatchResult({ deltaRR: NaN, tierStatus: 'MAINTAINED' })).toBe(false);
    });

    it('GIVEN null/undefined body THEN invalid', () => {
        expect(isValidMatchResult(null)).toBe(false);
        expect(isValidMatchResult(undefined)).toBe(false);
        expect(isValidMatchResult({})).toBe(false);
    });
});

describe('resolveHalUrl (follow links, never rebuild routes)', () => {
    it('GIVEN an absolute cross-service href THEN used verbatim (frontend need not know the host)', () => {
        expect(resolveHalUrl('http://analytics.internal/api/v1/matches/submit'))
            .toBe('http://analytics.internal/api/v1/matches/submit');
        expect(resolveHalUrl('https://svc.gcp.example/submit'))
            .toBe('https://svc.gcp.example/submit');
    });

    it('GIVEN a service-relative href THEN prefixed with the roster service base', () => {
        const out = resolveHalUrl('/api/v1/rosters/r-101/lock');
        expect(out.endsWith('/api/v1/rosters/r-101/lock')).toBe(true);
        expect(out).not.toBe('/api/v1/rosters/r-101/lock'); // something was prefixed
    });
});

describe('HATEOAS Captain Transfer (/rosters/{id}/captain)', () => {
    const draftRosterForCaptain = () => ({
        id: 'r-101',
        captainId: 'p-001',
        mapName: 'Ascent',
        status: 'DRAFT',
        members: [
            { slot: 1, playerId: 'p-001', playerTag: 'ProGamer#EUW', agentKey: 'jett', roleType: 'CAPTAIN' },
            { slot: 2, playerId: 'p-002', playerTag: 'Tactician#UA', agentKey: 'omen', roleType: 'PLAYER' }
        ],
        _links: {
            self: { href: '/api/v1/rosters/r-101', method: 'GET' },
            add_agent: { href: '/api/v1/rosters/r-101/agents', method: 'POST' },
            transfer_captain: { href: '/api/v1/rosters/r-101/captain', method: 'PUT' },
            lock_in: { href: '/api/v1/rosters/r-101/lock', method: 'POST' }
        }
    });

    beforeEach(() => {
        document.body.innerHTML = `
            <div id="env-mode-badge">Mode: Local Fullstack</div>
            <div id="auth-box"></div>
            <div id="user-select"></div>
            <div id="roster-header"></div>
            <div id="agents-grid"></div>
            <div id="hateoas-actions"></div>
            <div id="match-result-card"></div>
        `;
        localStorage.setItem('jwt_token', 'jwt-token-for-ProGamer#EUW');
        localStorage.setItem('user_id', 'p-001');
    });

    afterEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
    });

    it('GIVEN Roster WITH _links.transfer_captain THEN renders Transfer Captain controls for non-captain members', () => {
        renderRosterUI(draftRosterForCaptain());

        const btn = document.getElementById('transfer-captain-btn');
        const select = document.getElementById('transfer-captain-select');
        const memberBtns = document.querySelectorAll('.transfer-captain-member-btn');

        expect(btn).not.toBeNull();
        expect(btn.disabled).toBe(false);
        expect(select.value).toBe('p-002');
        expect(memberBtns.length).toBe(1);
        expect(memberBtns[0].dataset.transferPlayerId).toBe('p-002');
    });

    it('GIVEN Roster WITHOUT _links.transfer_captain (Pure View) THEN does NOT render Transfer Captain controls', () => {
        const nonCaptainView = {
            ...draftRosterForCaptain(),
            _links: {
                self: { href: '/api/v1/rosters/r-101', method: 'GET' },
                add_agent: { href: '/api/v1/rosters/r-101/agents', method: 'POST' }
            }
        };
        renderRosterUI(nonCaptainView);

        expect(document.getElementById('transfer-captain-btn')).toBeNull();
        expect(document.querySelectorAll('.transfer-captain-member-btn').length).toBe(0);
    });

    it('GIVEN 200 OK on PUT _links.transfer_captain THEN sends newCaptainId and performs Re-GET updating _links', async () => {
        renderRosterUI(draftRosterForCaptain());

        const updatedRosterAfterReGet = {
            id: 'r-101',
            captainId: 'p-002',
            mapName: 'Ascent',
            status: 'DRAFT',
            members: [
                { slot: 1, playerId: 'p-001', playerTag: 'ProGamer#EUW', agentKey: 'jett', roleType: 'PLAYER' },
                { slot: 2, playerId: 'p-002', playerTag: 'Tactician#UA', agentKey: 'omen', roleType: 'CAPTAIN' }
            ],
            _links: {
                self: { href: '/api/v1/rosters/r-101', method: 'GET' },
                add_agent: { href: '/api/v1/rosters/r-101/agents', method: 'POST' }
            }
        };

        const fetchMock = vi.spyOn(globalThis, 'fetch')
            .mockResolvedValueOnce({
                ok: true,
                status: 200,
                text: async () => ''
            })
            .mockResolvedValueOnce({
                ok: true,
                status: 200,
                json: async () => updatedRosterAfterReGet,
                text: async () => JSON.stringify(updatedRosterAfterReGet)
            });

        const result = await transferCaptain('p-002');

        expect(result.ok).toBe(true);
        expect(result.status).toBe(200);
        expect(fetchMock).toHaveBeenCalledTimes(2);

        // 1st call: PUT following _links.transfer_captain
        const [putUrl, putOpts] = fetchMock.mock.calls[0];
        expect(putUrl).toMatch(/\/api\/v1\/rosters\/r-101\/captain$/);
        expect(putOpts.method).toBe('PUT');
        expect(JSON.parse(putOpts.body)).toEqual({ newCaptainId: 'p-002' });
        expect(putOpts.headers['Authorization']).toBe('Bearer jwt-token-for-ProGamer#EUW');
        expect(putOpts.headers['X-Player-Id']).toBe('p-001');

        // 2nd call: Re-GET roster to refresh HATEOAS _links
        const [getUrl] = fetchMock.mock.calls[1];
        expect(getUrl).toMatch(/\/api\/v1\/rosters\/r-101$/);

        // UI reflects updated _links (p-001 is no longer captain -> transfer & lock buttons removed)
        expect(document.getElementById('transfer-captain-btn')).toBeNull();
        expect(document.getElementById('lock-btn')).toBeNull();
        expect(document.getElementById('agents-grid').textContent).toContain('CAPTAIN');
    });

    it('GIVEN 400 Bad Request from API THEN displays 400 error message and does not Re-GET', async () => {
        renderRosterUI(draftRosterForCaptain());

        const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce({
            ok: false,
            status: 400,
            text: async () => JSON.stringify({
                code: 'SELF_CAPTAIN_TRANSFER',
                message: 'newCaptainId must differ from the current captain ID'
            })
        });

        const result = await transferCaptain('p-001');

        expect(result.ok).toBe(false);
        expect(result.status).toBe(400);
        expect(result.code).toBe('SELF_CAPTAIN_TRANSFER');
        expect(fetchMock).toHaveBeenCalledTimes(1);
        const cardText = document.getElementById('match-result-card').textContent;
        expect(cardText).toContain('400');
        expect(cardText).toContain('newCaptainId must differ from the current captain ID');
    });

    it('GIVEN 403 Forbidden from API THEN displays 403 Forbidden error card and does not Re-GET', async () => {
        renderRosterUI(draftRosterForCaptain());

        const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce({
            ok: false,
            status: 403,
            text: async () => JSON.stringify({
                code: 'FORBIDDEN_NOT_CAPTAIN',
                message: 'Only roster captain (p-001) can perform this action'
            })
        });

        const result = await transferCaptain('p-002');

        expect(result.ok).toBe(false);
        expect(result.status).toBe(403);
        expect(result.code).toBe('FORBIDDEN_NOT_CAPTAIN');
        expect(fetchMock).toHaveBeenCalledTimes(1);
        const cardText = document.getElementById('match-result-card').textContent;
        expect(cardText).toContain('403');
        expect(cardText).toContain('Only roster captain (p-001) can perform this action');
    });

    it('GIVEN 409 Conflict from API (roster LOCKED/ARCHIVED) THEN displays 409 Conflict card and does not Re-GET', async () => {
        renderRosterUI(draftRosterForCaptain());

        const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValueOnce({
            ok: false,
            status: 409,
            text: async () => JSON.stringify({
                code: 'ROSTER_NOT_IN_DRAFT',
                message: 'Cannot transfer captain when roster status is LOCKED'
            })
        });

        const result = await transferCaptain('p-002');

        expect(result.ok).toBe(false);
        expect(result.status).toBe(409);
        expect(result.code).toBe('ROSTER_NOT_IN_DRAFT');
        expect(fetchMock).toHaveBeenCalledTimes(1);
        const cardText = document.getElementById('match-result-card').textContent;
        expect(cardText).toContain('409');
        expect(cardText).toContain('Cannot transfer captain when roster status is LOCKED');
    });
});

describe('Observability pre-warming (prewarmCloudServices)', () => {
    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('GIVEN live service URLs WHEN prewarmCloudServices runs THEN pings GET /api/v1/health on roster and analytics services', () => {
        const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue({ ok: true, status: 200 });

        prewarmCloudServices('https://roster.run.app', 'https://analytics.run.app');

        expect(fetchMock).toHaveBeenCalledTimes(2);
        expect(fetchMock.mock.calls[0][0]).toBe('https://roster.run.app/api/v1/health');
        expect(fetchMock.mock.calls[1][0]).toBe('https://analytics.run.app/api/v1/health');
    });

    it('GIVEN mock mode WHEN prewarmCloudServices runs THEN does not send network requests', () => {
        const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue({ ok: true, status: 200 });

        prewarmCloudServices('mock', 'mock');

        expect(fetchMock).not.toHaveBeenCalled();
    });
});
