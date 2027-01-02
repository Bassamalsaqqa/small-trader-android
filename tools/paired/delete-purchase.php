<?php

declare(strict_types=1);

use App\Livewire\Pages\Purchasing\PurchaseDetail;
use App\Models\AuditEvent;
use App\Models\Company;
use App\Models\CompanyUser;
use App\Models\Purchase;
use App\Models\User;
use App\Support\Tenancy\CompanyContext;
use Illuminate\Support\Facades\Crypt;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Str;

if (PHP_SAPI !== 'cli' || $argc !== 2 || ! in_array($argv[1], ['delete', 'verify'], true)
    || getenv('PAIRED_EXECUTE') !== 'synthetic-only'
    || getenv('PAIRED_ASSISTANT') !== 'synthetic-only' || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    exit(1);
}
require __DIR__.'/boot.php'; // Verifies disposable database ownership before any fixture access.
set_exception_handler(static function (Throwable $error): never {
    fwrite(STDERR, 'Purchase receipt fixture failed ('.get_class($error).').'.PHP_EOL);
    exit(1);
});
$dir = getenv('PAIRED_PRIVATE_DIR');
$read = static fn (string $name): array => json_decode(file_get_contents($dir.'/'.$name), true, flags: JSON_THROW_ON_ERROR);
$fixture = $read('assistant.json');
$request = $read('purchase-delete.json');
if (array_keys($request) !== ['id'] || ! is_string($request['id']) || ! Str::isUlid($request['id'])) {
    throw new RuntimeException('Missing purchase identity.');
}
$id = $request['id'];
$company = Company::where('public_id', $fixture['company'])->sole();
$owner = User::where('public_id', $fixture['actor'])->sole();
auth()->setUser($owner);
$context = app(CompanyContext::class);
$context->setCompany($company, $owner);
$scope = ['company_id' => $company->id];
if (! CompanyUser::where($scope)->active()->where('user_id', $owner->id)->where('is_owner', true)->exists()
    || ! $owner->hasRole('Owner') || ! $owner->hasPermissionTo('purchasing.purchase.edit_draft')
    || ! $owner->hasPermissionTo('purchasing.cost.view')) {
    throw new RuntimeException('Owner scope mismatch.');
}

// Bind the public ID to exactly one committed native receipt, not just an invoice number.
$receipts = DB::table('assistant_operations')->where($scope)->where('actor_id', $owner->id)
    ->where('channel', 'native')->where('action_family', 'purchase.draft')->where('state', 'committed')
    ->get()->filter(static function ($row) use ($company, $id): bool {
        $card = json_decode(Crypt::decryptString($row->sealed_receipt), true, flags: JSON_THROW_ON_ERROR)['card'];
        return $card['company_id'] === $company->public_id && $card['operation_ref'] === $row->operation_ref
            && $card['action'] === 'purchase.draft' && $card['kind'] === 'record_result' && $card['state'] === 'saved'
            && $card['record']['id'] === $id && $card['record']['number'] === null;
    });
$receipt = $receipts->sole();
$events = static fn (string $key) => AuditEvent::where($scope)->where('subject_type', Purchase::class)->where('event_key', 'purchase.draft.'.$key);
$snapshot = static function (?int $omitDraft = null, array $omitLines = []) use ($receipt): array {
    $result = ['receipt' => hash('sha256', $receipt->operation_ref.$receipt->sealed_receipt)];
    foreach (['purchases', 'purchase_lines', 'purchase_line_lots', 'stock_movements', 'inventory_operations',
        'inventory_lots', 'inventory_balances', 'inventory_cost_states', 'inventory_lot_balances',
        'document_sequences', 'landed_cost_allocations', 'goods_receipt_notes', 'purchase_returns',
        'assistant_operations', 'assistant_delivery_intents', 'posting_batches', 'posting_lines', 'vendor_payments', 'vendor_payment_allocations'] as $table) {
        $query = DB::table($table)->orderBy(str_starts_with($table, 'assistant_') ? 'operation_ref' : 'id');
        if ($omitDraft !== null) {
            match ($table) {
                'purchases' => $query->where('id', '!=', $omitDraft),
                'purchase_lines' => $query->where('purchase_id', '!=', $omitDraft),
                'purchase_line_lots' => $query->whereNotIn('purchase_line_id', $omitLines),
                default => null,
            };
        }
        $result[$table] = hash('sha256', serialize($query->get()->all()));
    }
    return $result;
};
$file = $dir.'/purchase-deleted-state.json';
if ($argv[1] === 'delete') {
    $draft = Purchase::where($scope)->where('vendor_invoice_number', '00024')->sole();
    if ($draft->public_id !== $id || ! $draft->isDraft() || $draft->created_by !== $owner->id
        || $draft->purchase_number !== null || $draft->posting_batch_id !== null || file_exists($file)) {
        throw new RuntimeException('Wrong purchase target.');
    }
    $subject = $draft->id;
    $created = $events('created')->where('subject_id', $subject)->sole();
    require_once __DIR__.'/purchase-draft.php';
    $lines = verifyPurchaseDraft($scope, '00024', $id, $read('purchase-delete-selection.json'));
    if ($created->actor_user_id !== $owner->id || $events('deleted')->where('subject_id', $subject)->exists()) {
        throw new RuntimeException('Unexpected creation history.');
    }
    $before = $snapshot($subject, $lines);
    $count = DB::table('purchases')->count();
    $page = new PurchaseDetail;
    $page->mount($id, $context);
    $page->deleteDraft($id);
    if (Livewire\store($page)->get('redirect') !== route('purchases.index')
        || DB::table('purchases')->count() !== $count - 1 || DB::table('purchase_lines')->where('purchase_id', $subject)->exists()
        || DB::table('purchase_line_lots')->whereIn('purchase_line_id', $lines)->exists()) {
        throw new RuntimeException('Ordinary deletion failed.');
    }
} else {
    $saved = $read('purchase-deleted-state.json');
    $subject = $saved['subject'];
    $created = $events('created')->where('subject_id', $subject)->sole();
}
$deleted = AuditEvent::where($scope)->where('event_key', 'purchase.draft.deleted')
    ->where('before_json->public_id', $id)->sole();
if ($deleted->subject_type !== Purchase::class || (int) $deleted->subject_id !== $subject
    || $created->actor_user_id !== $owner->id || $deleted->actor_user_id !== $owner->id
    || $created->id >= $deleted->id || ($deleted->before_json['public_id'] ?? null) !== $id
    || DB::table('purchases')->where('id', $subject)->orWhere('public_id', $id)->exists()
    || Purchase::where($scope)->where('vendor_invoice_number', '00024')->exists()) {
    throw new RuntimeException('Missing or inconsistent draft history.');
}
$state = ['subject' => $subject, 'created' => $created->id, 'deleted' => $deleted->id,
    'creation_count' => $events('created')->count(), 'deletion_count' => $events('deleted')->count(), 'effects' => $snapshot()];
if ($argv[1] === 'delete') {
    if ($before !== $state['effects']) {
        throw new RuntimeException('Unexpected economic effects.');
    }
    $json = json_encode($state, JSON_THROW_ON_ERROR);
    if (file_put_contents($file, $json, LOCK_EX) !== strlen($json)) {
        throw new RuntimeException('Could not persist the private checkpoint.');
    }
} elseif ($state !== $saved) {
    throw new RuntimeException('Recovery changed purchase history or economic effects.');
}
