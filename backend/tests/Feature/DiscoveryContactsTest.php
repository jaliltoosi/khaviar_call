<?php

namespace Tests\Feature;

use Illuminate\Foundation\Testing\RefreshDatabase;
use Illuminate\Support\Str;
use Tests\TestCase;

class DiscoveryContactsTest extends TestCase
{
    use RefreshDatabase;

    /** @return array{token: string, uuid: string, device_uuid: string} */
    private function registerUser(string $username, string $displayName, ?string $deviceName = 'Test Phone'): array
    {
        $deviceUuid = (string) Str::uuid();
        $response = $this->postJson('/api/v1/auth/register', [
            'username' => $username,
            'display_name' => $displayName,
            'password' => 'secret-pass-1',
            'password_confirmation' => 'secret-pass-1',
            'device' => [
                'device_uuid' => $deviceUuid,
                'name' => $deviceName,
                'platform' => 'android',
            ],
        ])->assertCreated();

        return [
            'token' => $response->json('token'),
            'uuid' => $response->json('user.uuid'),
            'device_uuid' => $deviceUuid,
        ];
    }

    private function auth(string $token): static
    {
        // Drop cached Sanctum guard state between simulated HTTP requests in one test.
        $this->app['auth']->forgetGuards();

        return $this->withHeader('Authorization', 'Bearer '.$token);
    }

    public function test_users_can_be_found_by_username_and_uuid(): void
    {
        $alice = $this->registerUser('alice_1', 'Alice');
        $bob = $this->registerUser('bob_2', 'Bob Builder');

        $this->auth($alice['token'])
            ->getJson('/api/v1/users/search?q=bob')
            ->assertOk()
            ->assertJsonCount(1, 'data')
            ->assertJsonPath('data.0.uuid', $bob['uuid'])
            ->assertJsonPath('data.0.username', 'bob_2')
            ->assertJsonPath('data.0.presence.status', 'online');

        // UUID search returns the exact user.
        $this->auth($alice['token'])
            ->getJson('/api/v1/users/search?q='.$bob['uuid'])
            ->assertOk()
            ->assertJsonCount(1, 'data')
            ->assertJsonPath('data.0.uuid', $bob['uuid']);

        // Self is never returned.
        $this->auth($alice['token'])
            ->getJson('/api/v1/users/search?q=alice')
            ->assertOk()
            ->assertJsonCount(0, 'data');

        $this->auth($alice['token'])
            ->getJson('/api/v1/users/'.$bob['uuid'])
            ->assertOk()
            ->assertJsonPath('user.username', 'bob_2');

        // Too short queries are ignored.
        $this->auth($alice['token'])
            ->getJson('/api/v1/users/search?q=b')
            ->assertOk()
            ->assertJsonCount(0, 'data');
    }

    public function test_contacts_can_be_added_listed_renamed_and_removed(): void
    {
        $alice = $this->registerUser('alice_1', 'Alice');
        $bob = $this->registerUser('bob_2', 'Bob');

        $this->auth($alice['token'])
            ->postJson('/api/v1/contacts', ['user_uuid' => $bob['uuid'], 'alias' => 'Bestie'])
            ->assertCreated()
            ->assertJsonPath('contact.alias', 'Bestie')
            ->assertJsonPath('contact.user.uuid', $bob['uuid'])
            ->assertJsonPath('contact.user.presence.status', 'online');

        // Adding yourself is rejected.
        $this->auth($alice['token'])
            ->postJson('/api/v1/contacts', ['user_uuid' => $alice['uuid']])
            ->assertStatus(422);

        $this->auth($alice['token'])
            ->getJson('/api/v1/contacts')
            ->assertOk()
            ->assertJsonCount(1, 'data')
            ->assertJsonPath('data.0.alias', 'Bestie');

        $this->auth($alice['token'])
            ->patchJson('/api/v1/contacts/'.$bob['uuid'], ['alias' => 'Bobby'])
            ->assertOk()
            ->assertJsonPath('contact.alias', 'Bobby');

        $this->auth($alice['token'])
            ->deleteJson('/api/v1/contacts/'.$bob['uuid'])
            ->assertOk();

        $this->auth($alice['token'])
            ->getJson('/api/v1/contacts')
            ->assertOk()
            ->assertJsonCount(0, 'data');
    }

    public function test_blocking_hides_users_from_search_and_lookup_and_removes_contacts(): void
    {
        $alice = $this->registerUser('alice_1', 'Alice');
        $bob = $this->registerUser('bob_2', 'Bob');

        $this->auth($alice['token'])
            ->postJson('/api/v1/contacts', ['user_uuid' => $bob['uuid']])
            ->assertCreated();
        $this->auth($bob['token'])
            ->postJson('/api/v1/contacts', ['user_uuid' => $alice['uuid']])
            ->assertCreated();

        $this->auth($alice['token'])
            ->postJson('/api/v1/blocks', ['user_uuid' => $bob['uuid']])
            ->assertCreated()
            ->assertJsonPath('block.user.uuid', $bob['uuid']);

        // Both directions of the contact relationship are removed.
        $this->auth($alice['token'])->getJson('/api/v1/contacts')->assertJsonCount(0, 'data');
        $this->auth($bob['token'])->getJson('/api/v1/contacts')->assertJsonCount(0, 'data');

        // Hidden from search and direct lookup for both sides.
        $this->auth($alice['token'])->getJson('/api/v1/users/search?q=bob')->assertJsonCount(0, 'data');
        $this->auth($bob['token'])->getJson('/api/v1/users/search?q=alice')->assertJsonCount(0, 'data');
        $this->auth($alice['token'])->getJson('/api/v1/users/'.$bob['uuid'])->assertNotFound();
        $this->auth($bob['token'])->getJson('/api/v1/users/'.$alice['uuid'])->assertNotFound();

        // Neither side can re-add the other while blocked.
        $this->auth($alice['token'])
            ->postJson('/api/v1/contacts', ['user_uuid' => $bob['uuid']])
            ->assertForbidden();
        $this->auth($bob['token'])
            ->postJson('/api/v1/contacts', ['user_uuid' => $alice['uuid']])
            ->assertForbidden();

        $this->auth($alice['token'])
            ->getJson('/api/v1/blocks')
            ->assertOk()
            ->assertJsonCount(1, 'data');

        $this->auth($alice['token'])
            ->postJson('/api/v1/blocks', ['user_uuid' => $alice['uuid']])
            ->assertStatus(422);

        $this->auth($alice['token'])
            ->deleteJson('/api/v1/blocks/'.$bob['uuid'])
            ->assertOk();

        $this->auth($alice['token'])->getJson('/api/v1/users/search?q=bob')->assertJsonCount(1, 'data');
        $this->auth($alice['token'])
            ->postJson('/api/v1/contacts', ['user_uuid' => $bob['uuid']])
            ->assertCreated();
    }

    public function test_presence_heartbeat_and_logout_update_presence(): void
    {
        $alice = $this->registerUser('alice_1', 'Alice');
        $bob = $this->registerUser('bob_2', 'Bob');

        $this->auth($alice['token'])
            ->postJson('/api/v1/auth/logout')
            ->assertOk();

        $this->auth($bob['token'])
            ->getJson('/api/v1/users/'.$alice['uuid'])
            ->assertOk()
            ->assertJsonPath('user.presence.status', 'offline');

        $this->app['auth']->forgetGuards();
        $this->withHeader('Authorization', '')->getJson('/api/v1/me')->assertUnauthorized();

        // Re-login marks Alice online again and returns a fresh token.
        $login = $this->postJson('/api/v1/auth/login', [
            'identifier' => 'alice_1',
            'password' => 'secret-pass-1',
            'device' => [
                'device_uuid' => $alice['device_uuid'],
                'name' => 'Test Phone',
                'platform' => 'android',
            ],
        ])->assertOk();

        $newToken = $login->json('token');
        $this->auth($bob['token'])
            ->getJson('/api/v1/users/'.$alice['uuid'])
            ->assertJsonPath('user.presence.status', 'online');


        $this->auth($newToken)
            ->postJson('/api/v1/presence/heartbeat', ['device_uuid' => $alice['device_uuid']])
            ->assertOk()
            ->assertJsonPath('status', 'online');

        // Unknown device is rejected.
        $this->auth($newToken)
            ->postJson('/api/v1/presence/heartbeat', ['device_uuid' => (string) Str::uuid()])
            ->assertNotFound();
    }
}
