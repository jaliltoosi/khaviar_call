<?php

namespace App\Services;

use App\Models\User;

class RecoveryCodeService
{
    private const ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

    /**
     * Replaces all existing recovery codes with a fresh set.
     * Only hashes are stored; the plaintext codes are returned once.
     *
     * @return list<string>
     */
    public function generate(User $user): array
    {
        $user->recoveryCodes()->delete();

        $count = (int) config('khaviar.recovery_code_count', 8);
        $codes = [];

        for ($i = 0; $i < $count; $i++) {
            $plain = $this->randomCode();
            $user->recoveryCodes()->create([
                'code_hash' => $this->hash($plain),
            ]);
            $codes[] = $plain;
        }

        return $codes;
    }

    /** Consumes a single-use recovery code. Returns false if it is unknown or already used. */
    public function consume(User $user, string $plain): bool
    {
        $code = $user->recoveryCodes()
            ->whereNull('used_at')
            ->where('code_hash', $this->hash($plain))
            ->first();

        if ($code === null) {
            return false;
        }

        $code->forceFill(['used_at' => now()])->save();

        return true;
    }

    private function randomCode(): string
    {
        $raw = '';
        $max = strlen(self::ALPHABET) - 1;
        for ($i = 0; $i < 12; $i++) {
            $raw .= self::ALPHABET[random_int(0, $max)];
        }

        return substr($raw, 0, 4).'-'.substr($raw, 4, 4).'-'.substr($raw, 8, 4);
    }

    private function normalize(string $code): string
    {
        return strtoupper((string) preg_replace('/[^A-Za-z0-9]/', '', $code));
    }

    private function hash(string $plain): string
    {
        return hash('sha256', $this->normalize($plain));
    }
}
