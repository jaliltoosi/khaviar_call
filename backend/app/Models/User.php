<?php

namespace App\Models;

use Database\Factories\UserFactory;
use Illuminate\Database\Eloquent\Factories\HasFactory;
use Illuminate\Database\Eloquent\Relations\HasMany;
use Illuminate\Foundation\Auth\User as Authenticatable;
use Illuminate\Notifications\Notifiable;
use Illuminate\Support\Str;
use Laravel\Sanctum\HasApiTokens;

class User extends Authenticatable
{
    /** @use HasFactory<UserFactory> */
    use HasApiTokens, HasFactory, Notifiable;

    /**
     * The attributes that are mass assignable.
     *
     * @var list<string>
     */
    protected $fillable = [
        'user_uuid',
        'username',
        'display_name',
        'email',
        'password',
        'last_seen_at',
    ];

    /**
     * The attributes that should be hidden for serialization.
     *
     * @var list<string>
     */
    protected $hidden = [
        'password',
        'remember_token',
    ];

    protected static function booted(): void
    {
        static::creating(function (User $user) {
            if (empty($user->user_uuid)) {
                $user->user_uuid = (string) Str::uuid();
            }
        });
    }

    /**
     * Get the attributes that should be cast.
     *
     * @return array<string, string>
     */
    protected function casts(): array
    {
        return [
            'email_verified_at' => 'datetime',
            'last_seen_at' => 'datetime',
            'password' => 'hashed',
        ];
    }

    public function devices(): HasMany
    {
        return $this->hasMany(Device::class);
    }

    public function recoveryCodes(): HasMany
    {
        return $this->hasMany(RecoveryCode::class);
    }

    public function contacts(): HasMany
    {
        return $this->hasMany(Contact::class);
    }

    public function blockedUsers(): HasMany
    {
        return $this->hasMany(BlockedUser::class);
    }

    public function presence(): HasMany
    {
        return $this->hasMany(Presence::class);
    }

    /** True when at least one non-revoked device reported a recent heartbeat. */
    public function isOnline(): bool
    {
        $ttl = (int) config('khaviar.presence_ttl_seconds', 30);
        $threshold = now()->subSeconds($ttl);
        $rows = $this->relationLoaded('presence') ? $this->presence : $this->presence()->get();

        foreach ($rows as $row) {
            if ($row->status === 'online' && $row->last_seen_at !== null && $row->last_seen_at->gte($threshold)) {
                return true;
            }
        }

        return false;
    }

    /** True when either user has blocked the other. */
    public function isBlockedWith(User $other): bool
    {
        return BlockedUser::query()
            ->where(function ($q) use ($other) {
                $q->where('user_id', $this->id)->where('blocked_user_id', $other->id);
            })
            ->orWhere(function ($q) use ($other) {
                $q->where('user_id', $other->id)->where('blocked_user_id', $this->id);
            })
            ->exists();
    }
}
