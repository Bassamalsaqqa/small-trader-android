<?php

declare(strict_types=1);

use App\Models\{Customer, Vendor};
use Illuminate\Support\Facades\DB;

if (!isset($scope, $owner, $company, $dir) || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing isolated clarification context.');
}
$before = json_decode(file_get_contents($dir.'/before-clarifications.json'), true, flags: JSON_THROW_ON_ERROR);
if ($before['verified_approvals'] !== 51 || $before['verified_movements'] !== 9) {
    throw new RuntimeException('Missing inventory checkpoint.');
}
$snapshot = static function (): string {
    $rows = postingEvidenceSnapshot();
    foreach (['customers', 'vendors', 'sales_invoices', 'sales_invoice_lines', 'customer_payments',
        'customer_payment_allocations', 'inventory_balances', 'inventory_cost_states', 'money_accounts',
        'document_sequences', 'assistant_message_outbox'] as $table) {
        $rows[$table] = DB::table($table)->orderBy('id')->get()->all();
    }
    return hash('sha256', serialize($rows));
};
if ($argv[1] === 'homonyms') {
    auth()->setUser($owner);
    foreach ([Customer::class, Vendor::class] as $model) {
        foreach ([1, 2] as $number) {
            $model::create($scope + ['name_en' => 'Ahmad', 'name_ar' => 'أحمد',
                'code' => class_basename($model).$number, 'phone' => '555123456', 'status' => 'active']);
        }
    }
    file_put_contents($dir.'/clarification-snapshot', $snapshot());
    return;
}
$effects = file($dir.'/balance-effects', FILE_IGNORE_NEW_LINES);
if (count($effects) !== 12 || !hash_equals(file_get_contents($dir.'/clarification-snapshot'), $snapshot())) {
    throw new RuntimeException('Missing balance reads or unexpected business changes.');
}
foreach ($effects as $index => $effect) {
    if (json_decode($effect, true, flags: JSON_THROW_ON_ERROR) !== ['unchanged' => true, 'selected' => $index % 3 === 1]) {
        throw new RuntimeException('Unexpected account selection.');
    }
}
$result = json_decode(file_get_contents($dir.'/clarifications-result.json'), true, flags: JSON_THROW_ON_ERROR);
if (($result['retired_confirmation_status'] ?? null) !== 409) {
    throw new RuntimeException('Missing conflict on retired cash confirmation.');
}
$ops = DB::table('assistant_operations')->where($scope);
$refs = (clone $ops)->pluck('operation_ref');
if ($refs->count() !== 53 || DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->count() !== 51) {
    throw new RuntimeException('Unexpected operation or delivery after switching to credit.');
}
foreach (['sale.cash.partial' => 'cancelled', 'sale.draft' => 'awaiting_confirmation'] as $action => $state) {
    $op = (clone $ops)->where('operation_ref', $result[$action])->sole();
    if ($op->channel !== 'native' || $op->actor_id !== $owner->id || $op->state !== $state
        || $op->action_family !== $action || $op->request_key !== null || ($op->sealed_review === null) !== ($state === 'cancelled')) {
        throw new RuntimeException('Invalid retirement or unsaved review.');
    }
}
checkAssistantReconciliations($company);
echo json_encode($before + ['balance_selections' => 4, 'direct_balances' => 4, 'cash_retired' => true,
    'retired_confirmation_status' => $result['retired_confirmation_status'], 'unsaved_draft' => true], JSON_THROW_ON_ERROR);
