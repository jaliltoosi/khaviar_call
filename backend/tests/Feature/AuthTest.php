<?php

namespace Tests\Feature;

use App\Models\User;
use Illuminate\Foundation\Testing\RefreshDatabase;
use Illuminate\Support\Str;
use Tests\TestCase;

class AuthTest extends TestCase
{
    use RefreshDatabase;

    private function devicePayload(?string $uuid = null, string $name = 'Pixel Test'): array
    {
        return [
            'device_uuid' => $uuid ?? (string) Str::uuid(),
            'name' => $name,
            'platform' => 'android',
        ];
    }

    private function register(string $username = 'alice_1', string $password = 'secret-pass-1', ?array $device = null)
    {
        return $this->postJson('/api/v1/auth/register', [
            'username' => $username,
            'display_name' => 'Alice',
            'password' => $password,
            'password_confirmation' => $password,
            'device' => $device ?? $this->devicePayload(),
        ]);
    }

    public function test_register_creates_user_uuid_device_and_recovery_codes(): void
    {
        $response = $this->register();

        $response->assertCreated()
            ->assertJsonStructure([
                'user' => ['uuid', 'username', 'display_name', 'presence' => ['status', 'last_seen_at']],
                'device' => ['uuid', 'name', 'platform', 'is_current', 'last_seen_at'],
                'token',
                'token_type',
                'recovery_codes',
            ])
            ->assertJsonPath('user.username', 'alice_1')
            ->assertJsonPath('user.presence.status', 'online')
            ->assertJsonPath('device.is_current', true)
            ->assertJsonPath('token_type', 'Bearer');

        $this->assertTrue(Str::isUuid($response->json('user.uuid')));
        $this->assertTrue(Str::isUuid($response->json('device.uuid')));
        $this->assertCount((int) config('khaviar.recovery_code_count'), $response->json('recovery_codes'));
        $this->assertDatabaseHas('users', ['username' => 'alice_1']);
        $this->assertDatabaseCount('recovery_codes', (int) config('khaviar.recovery_code_count'));
        $this->assertDatabaseCount('presence', 1);
    }

    public function test_register_rejects_duplicate_username_and_invalid_input(): void
    {
        $this->register()->assertCreated();
        $this->register()->assertStatus(422)->assertJsonValidationErrors('username');

        $this->postJson('/api/v1/auth/register', [
            'username' => 'Bad Name!',
            'password' => 'secret-pass-1',
            'password_confirmation' => 'secret-pass-1',
            'device' => $this->devicePayload(),
        ])->assertStatus(422)->assertJsonValidationErrors('username');
    }

    public function test_login_works_and_registers_a_second_device(): void
    {
        $firstDevice = $this->devicePayload(null, 'Phone One');
        $this->register('bob_2', 'secret-pass-2', $firstDevice)->assertCreated();

        $secondDevice = $this->devicePayload(null, 'Tablet Two');
        $login = $this->postJson('/api/v1/auth/login', [
            'identifier' => 'bob_2',
            'password' => 'secret-pass-2',
            'device' => $secondDevice,
        ]);

        $login->assertOk()
            ->assertJsonPath('user.username', 'bob_2')
            ->assertJsonPath('device.name', 'Tablet Two')
            ->assertJsonPath('device.is_current', true);

        $token = $login->json('token');
        $this->withHeader('Authorization', 'Bearer '.$token)
            ->getJson('/api/v1/me')
            ->assertOk()
            ->assertJsonCount(2, 'devices')
            ->assertJsonPath('user.username', 'bob_2');
    }

    public function test_login_rejects_wrong_password(): void
    {
        $this->register('carol_3', 'secret-pass-3')->assertCreated();

        $this->postJson('/api/v1/auth/login', [
            'identifier' => 'carol_3',
            'password' => 'wrong-password',
            'device' => $this->devicePayload(),
        ])->assertStatus(422)->assertJsonValidationErrors('identifier');
    }

    public function test_logout_revokes_current_token_and_marks_presence_offline(): void
    {
        $register = $this->register('dave_4')->assertCreated();
        $token = $register->json('token');
        $user = User::where('username', 'dave_4')->firstOrFail();

        $this->withHeader('Authorization', 'Bearer '.$token)
            ->postJson('/api/v1/auth/logout')
            ->assertOk();

        $this->assertDatabaseMissing('personal_access_tokens', ['tokenable_id' => $user->id]);
        $this->assertDatabaseHas('presence', ['user_id' => $user->id, 'status' => 'offline']);

        // The HTTP app instance is reused inside one PHPUnit test; drop cached guards
        // so the next request really re-authenticates with the revoked token.
        $this->app['auth']->forgetGuards();
        $this->withHeader('Authorization', 'Bearer '.$token)
            ->getJson('/api/v1/me')
            ->assertUnauthorized();
    }

    public function test_recovery_code_resets_password_and_revokes_old_tokens(): void
    {
        $register = $this->register('erin_5', 'old-password-1')->assertCreated();
        $oldToken = $register->json('token');
        $code = $register->json('recovery_codes.0');

        $recover = $this->postJson('/api/v1/auth/recover', [
            'username' => 'erin_5',
            'recovery_code' => $code,
            'password' => 'new-password-2',
            'password_confirmation' => 'new-password-2',
            'device' => $this->devicePayload(),
        ]);

        $recover->assertOk()->assertJsonStructure(['user', 'device', 'token', 'recovery_codes']);

        $this->app['auth']->forgetGuards();
        $this->withHeader('Authorization', 'Bearer '.$oldToken)
            ->getJson('/api/v1/me')
            ->assertUnauthorized();

        $this->postJson('/api/v1/auth/login', [
            'identifier' => 'erin_5',
            'password' => 'old-password-1',
            'device' => $this->devicePayload(),
        ])->assertStatus(422);

        $this->postJson('/api/v1/auth/login', [
            'identifier' => 'erin_5',
            'password' => 'new-password-2',
            'device' => $this->devicePayload(),
        ])->assertOk();

        // The used recovery code cannot be reused.
        $this->postJson('/api/v1/auth/recover', [
            'username' => 'erin_5',
            'recovery_code' => $code,
            'password' => 'another-pass-3',
            'password_confirmation' => 'another-pass-3',
            'device' => $this->devicePayload(),
        ])->assertStatus(422);
    }

    public function test_recovery_codes_can_be_regenerated_with_password(): void
    {
        $register = $this->register('frank_6', 'secret-pass-6')->assertCreated();
        $token = $register->json('token');

        $this->withHeader('Authorization', 'Bearer '.$token)
            ->postJson('/api/v1/auth/recovery-codes', ['password' => 'wrong'])
            ->assertStatus(422);

        $response = $this->withHeader('Authorization', 'Bearer '.$token)
            ->postJson('/api/v1/auth/recovery-codes', ['password' => 'secret-pass-6'])
            ->assertOk();

        $this->assertCount((int) config('khaviar.recovery_code_count'), $response->json('recovery_codes'));
    }

    public function test_devices_can_be_renamed_and_revoked(): void
    {
        $register = $this->register('grace_7')->assertCreated();
        $token = $register->json('token');
        $deviceUuid = $register->json('device.uuid');

        $this->withHeader('Authorization', 'Bearer '.$token)
            ->patchJson('/api/v1/devices/'.$deviceUuid, ['name' => 'Renamed Phone'])
            ->assertOk()
            ->assertJsonPath('device.name', 'Renamed Phone');

        $this->withHeader('Authorization', 'Bearer '.$token)
            ->deleteJson('/api/v1/devices/'.$deviceUuid)
            ->assertOk();

        $this->assertDatabaseHas('devices', ['device_uuid' => $deviceUuid, 'revoked_at' => now()->toDateTimeString()]);
        $this->app['auth']->forgetGuards();
        $this->withHeader('Authorization', 'Bearer '.$token)
            ->getJson('/api/v1/me')
            ->assertUnauthorized();
    }

    public function test_device_limit_is_enforced(): void
    {
        config(['khaviar.max_devices_per_user' => 1]);
        $this->register('henry_8', 'secret-pass-8')->assertCreated();

        $this->postJson('/api/v1/auth/login', [
            'identifier' => 'henry_8',
            'password' => 'secret-pass-8',
            'device' => $this->devicePayload(null, 'Second Device'),
        ])->assertStatus(422)->assertJsonValidationErrors('device');
    }

    public function test_protected_routes_require_a_token(): void
    {
        $this->getJson('/api/v1/me')->assertUnauthorized();
        $this->getJson('/api/v1/users/search?q=al')->assertUnauthorized();
        $this->getJson('/api/v1/contacts')->assertUnauthorized();
    }
}
