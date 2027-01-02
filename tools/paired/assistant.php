<?php

declare(strict_types=1);

use App\Models\{Company, CompanyMobileSetting, CustomerPayment, MobileEventReceipt, Product, SalesInvoice, StockMovement, User};
use App\Models\{Customer, Expense, ExpenseCategory, MoneyAccount, MoneyTransfer, Vendor, VendorPayment};
use App\Services\Accounting\{AccountingReconciliationService, Phase7ReconciliationService};
use App\Services\Inventory\InventoryReconciliationService;
use App\Services\Money\MoneyReconciliationService;
use App\Services\Purchasing\PayablesReconciliationService;
use App\Services\Sales\{CustomerCatalogService, SalesReconciliationService};
use App\Support\Tenancy\CompanyContext;
use Brick\Math\BigDecimal;
use Illuminate\Support\Facades\DB;
use Tests\Support\{AssistantPlatformFixture, AssistantSaleFixture};

if (getenv('PAIRED_ASSISTANT') !== 'synthetic-only' || getenv('PAIRED_OWNED_SLOT') !== '3342') {
    throw new RuntimeException('Missing owned Assistant pairing slot.');
}
require __DIR__.'/boot.php';
set_exception_handler(static function (Throwable $error): never {
    $location = $error->getFile() === __DIR__.'/verify-posting.php' ? ' at posting check '.$error->getLine() : '';
    fwrite(STDERR, 'Assistant pairing failed ('.get_class($error).')'.$location.".\n");
    exit(1);
});
$dir = getenv('PAIRED_PRIVATE_DIR');
$path = $dir.'/assistant.json';
if ($argv[1] === 'seed') {
    $fixture = new class {
        use AssistantSaleFixture;

        public function actingAs(User $user): void
        {
            auth()->setUser($user);
        }

        public function seed(): array
        {
            $this->assistantSaleFixture();
            AssistantPlatformFixture::enable($this->company);
            if (getenv('PAIRED_ASSISTANT_WORKFLOWS') !== false) {
                AssistantPlatformFixture::cashWorkflows($this->company, $this->owner);
            }
            if (getenv('PAIRED_ASSISTANT_PURCHASES') !== false) {
                // A sale ream and a purchase box must resolve to different mappings.
                $product = $this->products[0];
                \App\Models\ProductUnit::where('company_id', $this->company->id)
                    ->where('product_id', $product->id)->update(['is_default_purchase' => false]);
                \App\Models\ProductUnit::create(['company_id' => $this->company->id, 'product_id' => $product->id,
                    'unit_id' => $this->products[2]->base_unit_id, 'is_default_purchase' => true, 'conversion_to_base' => '10']);
            }
            if (getenv('PAIRED_ASSISTANT_STAFF') !== false) {
                $policy = \App\Models\AiCompanyPolicy::where('company_id', $this->company->id)->sole();
                $settings = $policy->settings ?? [];
                $settings['questions'] = ['enabled' => true, 'allowed_reports' => ['sales.summary'],
                    'statement_reports' => \App\Application\AI\Insights\StatementPolicy::KEYS];
                $policy->update(['settings' => $settings, 'follow_up_enabled' => getenv('PAIRED_ASSISTANT_FOLLOW_UP') === '1']);
            }
            $sharing = [];
            if (getenv('PAIRED_ASSISTANT_SHARING') !== false) {
                \Tests\Support\SyntheticStatementRecipient::configure();
                \Illuminate\Support\Facades\Http::preventStrayRequests();
                $this->actingAs($this->owner);
                app(CompanyContext::class)->setCompany($this->company, $this->owner);
                $this->customer->update(['whatsapp' => '15550102030', 'code' => '000940']);
                $from = $this->priorInvoice->issue_date->toDateString();
                $periods = [];
                foreach ([1, 2] as $days) {
                    $to = $this->priorInvoice->issue_date->copy()->addDays($days)->toDateString();
                    $share = app(\App\Services\Sales\PublicShareService::class)->createShare(
                        $this->company, $this->owner, \App\Models\PublicShare::SUBJECT_CUSTOMER_STATEMENT,
                        $this->customer->id, now()->addDay(), bin2hex(random_bytes(12)),
                        scope: ['from' => $from, 'to' => $to, 'locale' => 'en'])['share'];
                    \Tests\Support\SyntheticStatementRecipient::grant($share, $this->customer);
                    $periods[] = $to;
                }
                $sharing = ['sharing' => getenv('PAIRED_ASSISTANT_SHARING'), 'sharing_from' => $from,
                    'sharing_to' => $periods, 'sharing_party' => $this->customer->public_id];
            }
            $walkIn = app(CustomerCatalogService::class)->save($this->company, $this->owner, [
                'name_ar' => 'نقدي', 'name_en' => 'Walk in', 'default_currency_code' => 'ILS',
                'preferred_locale' => 'en', 'status' => 'active',
            ]);
            CompanyMobileSetting::updateOrCreate(['company_id' => $this->company->id], [
                'walk_in_customer_id' => $walkIn->id, 'default_warehouse_id' => $this->warehouse->id,
                'approved_cash_account_id' => $this->cash->id, 'offline_policy_enabled' => false,
            ]);
            $password = bin2hex(random_bytes(24));
            $this->owner->forceFill(['password' => password_hash($password, PASSWORD_BCRYPT)])->save();

            return $sharing + ['company' => $this->company->public_id, 'actor' => $this->owner->public_id,
                'email' => $this->owner->email, 'password' => $password, 'instruction' => self::SALE_EN, 'correction' => self::SALE_AR,
                'payroll_cash' => $this->cash->name_ar, 'warehouse_code' => $this->warehouse->code, 'shop_date' => now($this->company->timezone)->toDateString(),
                'prior' => $this->priorInvoice->id, 'source' => $this->priorInvoice->public_id,
                'products' => collect($this->products)->pluck('public_id', 'sku')->all()];
        }
    };
    $profiles = [];
    if (getenv('PAIRED_ASSISTANT_PROFILES') !== false) {
        $at = time();
        AssistantPlatformFixture::pairedAudio($at, true);
        file_put_contents($dir.'/audio-at', (string) $at);
        // Synthetic, single-channel AAC. No microphone, provider or external file.
        (new Symfony\Component\Process\Process(['ffmpeg', '-v', 'error', '-nostdin', '-cpucount', '1',
            '-filter_threads', '1', '-f', 'lavfi', '-i', 'sine=d=0.2', '-threads', '1', '-ac', '1',
            '-ar', '16000', '-c:a', 'aac', '-movflags', '+faststart', '-f', 'mp4', $dir.'/audio.mp4']))
            ->setTimeout(15)->mustRun();
        $profiles = ['profiles' => getenv('PAIRED_ASSISTANT_PROFILES')];
    }
    if (getenv('PAIRED_ASSISTANT_WORKFLOWS') !== false) {
        $profiles['workflows'] = getenv('PAIRED_ASSISTANT_WORKFLOWS');
    }
    if (getenv('PAIRED_ASSISTANT_RECORDS') !== false) {
        $profiles['records'] = getenv('PAIRED_ASSISTANT_RECORDS');
    }
    if (getenv('PAIRED_ASSISTANT_UPDATES') !== false) {
        $profiles['updates'] = getenv('PAIRED_ASSISTANT_UPDATES');
    }
    if (getenv('PAIRED_ASSISTANT_DRAFTS') !== false) {
        $profiles['drafts'] = getenv('PAIRED_ASSISTANT_DRAFTS');
        $profiles['catalog'] = getenv('PAIRED_ASSISTANT_CATALOG');
    }
    foreach (['directories', 'quotes', 'purchases', 'returns', 'stock_openings', 'aliases', 'clarifications', 'purchase_lifecycle'] as $profile) {
        $hash = getenv('PAIRED_ASSISTANT_'.strtoupper($profile));
        if ($hash !== false) {
            $profiles[$profile] = $hash;
        }
    }
    if (getenv('PAIRED_ASSISTANT_POSTING') !== false) {
        $profiles['posting'] = getenv('PAIRED_ASSISTANT_POSTING');
    }
    if (getenv('PAIRED_ASSISTANT_STAFF') !== false) {
        $profiles['staff'] = getenv('PAIRED_ASSISTANT_STAFF');
    }
    if (getenv('PAIRED_ASSISTANT_FOLLOW_UP') === '1') {
        $profiles['follow_up'] = '1';
    }
    $ordinary = json_decode(file_get_contents($dir.'/handoff.json'), true, flags: JSON_THROW_ON_ERROR);
    $data = $fixture->seed() + $profiles + ['foreign' => $ordinary['foreign_company'], 'expires' => time()+900,
        'android' => getenv('PAIRED_ANDROID_SHA'), 'backend' => getenv('PAIRED_BACKEND_SHA'),
        'manifest' => getenv('PAIRED_ASSISTANT_MANIFEST')];
    file_put_contents($path, json_encode($data, JSON_THROW_ON_ERROR));
    exit;
}
if (!in_array($argv[1], ['verify', 'updates', 'edits', 'extensions', 'posting', 'staff', 'returns', 'homonyms', 'clarifications', 'purchase-recovered'], true)) {
    throw new RuntimeException('Unknown fixture command.');
}
$data = json_decode(file_get_contents($path), true, flags: JSON_THROW_ON_ERROR);
$receipt = json_decode(file_get_contents($dir.'/assistant-result.json'), true, flags: JSON_THROW_ON_ERROR);
$company = Company::where('public_id', $data['company'])->sole();
$owner = User::where('public_id', $data['actor'])->sole();
app(CompanyContext::class)->setCompany($company, $owner);
$cashEnabled = isset($data['workflows']);
$work = $receipt['workflows'];
$records = $receipt['records'] ?? [];
if (count($records) !== (isset($data['records']) ? 5 : 0)) {
    throw new RuntimeException('Unexpected record count.');
}
$scope = ['company_id' => $company->id];
function checkAssistantReconciliations(Company $company): void
{
    foreach ([AccountingReconciliationService::class, SalesReconciliationService::class, MoneyReconciliationService::class,
        Phase7ReconciliationService::class, PayablesReconciliationService::class] as $service) {
        if (!app($service)->reconcile($company)->isHealthy) {
            throw new RuntimeException('Unhealthy reconciliation.');
        }
    }
    if (!app(InventoryReconciliationService::class)->auditCompany($company)->isHealthy) {
        throw new RuntimeException('Inventory reconciliation failed.');
    }
}

// Include every tenant in the isolated fixture so unrelated writes cannot hide behind a scoped count.
function postingEvidenceSnapshot(): array
{
    $snapshot = [];
    foreach (['stock_movements', 'opening_trade_items', 'posting_batches', 'posting_lines', 'inventory_operations',
        'sales_invoice_lot_allocations', 'sales_returns', 'sales_return_lines', 'sales_return_lot_allocations',
        'purchase_returns', 'purchase_return_lines', 'purchase_return_allocations', 'inventory_lots'] as $table) {
        $snapshot[$table] = DB::table($table)->orderBy('id')->get()
            ->mapWithKeys(static fn ($row) => [$row->id => hash('sha256', serialize($row))])->all();
    }

    return $snapshot;
}

function staffSnapshot(): array
{
    $snapshot = [];
    foreach (['employees', 'employee_advances', 'salary_entries', 'salary_payments', 'salary_advance_allocations',
        'salary_payment_allocations', 'posting_batches', 'posting_lines', 'document_sequences'] as $table) {
        foreach (DB::table($table)->orderBy('id')->get() as $row) {
            $snapshot[$table][$row->id] = $table === 'document_sequences'
                ? (array) $row : hash('sha256', serialize($row));
        }
    }

    return $snapshot;
}

function checkPostingEvidence(array $baseline, array $expectedIds): void
{
    $after = postingEvidenceSnapshot();
    foreach ($after as $table => $current) {
        $expected = $expectedIds[$table] ?? [];
        $old = $baseline[$table] ?? throw new RuntimeException('Missing posting baseline.');
        $added = array_keys(array_diff_key($current, $old));
        sort($added, SORT_NUMERIC);
        sort($expected, SORT_NUMERIC);
        if ($added !== $expected || array_diff_assoc($old, $current)) {
            throw new RuntimeException('Additional, missing or altered posting evidence in '.$table);
        }
    }
}

if (in_array($argv[1], ['homonyms', 'clarifications', 'purchase-recovered'], true)) {
    if (!isset($data['clarifications']) || $data['clarifications'] !== getenv('PAIRED_ASSISTANT_CLARIFICATIONS')) {
        throw new RuntimeException('Missing clarification guards.');
    }
    require __DIR__.'/verify-clarifications.php';
    exit;
}
if ($argv[1] === 'returns') {
    if (!isset($data['returns'], $data['stock_openings']) || $data['returns'] !== getenv('PAIRED_ASSISTANT_RETURNS')
        || $data['stock_openings'] !== getenv('PAIRED_ASSISTANT_STOCK_OPENINGS')) {
        throw new RuntimeException('Missing inventory guards.');
    }
    require __DIR__.'/verify-returns.php';
    exit;
}

if ($argv[1] === 'staff') {
    if (!isset($data['staff']) || $data['staff'] !== getenv('PAIRED_ASSISTANT_STAFF')) {
        throw new RuntimeException('Missing staff guard.');
    }
    require __DIR__.'/verify-staff.php';
    exit;
}
if ($argv[1] === 'posting') {
    if (!isset($data['posting']) || $data['posting'] !== getenv('PAIRED_ASSISTANT_POSTING')) {
        throw new RuntimeException('Missing posting guard.');
    }
    require __DIR__.'/verify-posting.php';
    exit;
}
if ($argv[1] === 'extensions') {
    foreach (['directories', 'quotes', 'purchases'] as $profile) {
        if (!isset($data[$profile]) || getenv('PAIRED_ASSISTANT_'.strtoupper($profile)) !== $data[$profile]) {
            throw new RuntimeException('Missing extended guard.');
        }
    }
    require __DIR__.'/verify-extensions.php';
    exit;
}
if ($argv[1] === 'edits') {
    if (!isset($data['drafts'], $data['catalog']) || getenv('PAIRED_ASSISTANT_DRAFTS') !== $data['drafts']
        || getenv('PAIRED_ASSISTANT_CATALOG') !== $data['catalog']) {
        throw new RuntimeException('Missing edit guard.');
    }
    require __DIR__.'/verify-edits.php';
    exit;
}
if ($argv[1] === 'updates') {
    if (!isset($data['updates']) || getenv('PAIRED_ASSISTANT_UPDATES') !== $data['updates']) {
        throw new RuntimeException('Missing updates guard.');
    }
    require __DIR__.'/verify-updates.php';
    exit;
}
$operations = DB::table('assistant_operations')->where($scope);
if (count($work) !== ($cashEnabled ? 4 : 0) || (clone $operations)->count() !== 1 + count($work) + count($records)
    || CustomerPayment::where($scope)->count() !== ($cashEnabled ? 2 : 1)) {
    throw new RuntimeException('Unexpected settlement count.');
}
$invoices = SalesInvoice::where($scope)->where('id', '!=', $data['prior']);
if ((clone $invoices)->count() !== ($records ? 2 : 1)) {
    throw new RuntimeException('Unexpected sale or draft.');
}
$invoice = $invoices->where('status', SalesInvoice::STATUS_POSTED)->sole();
$payment = CustomerPayment::where($scope)->where('public_id', $receipt['payment_id'])->sole();
$allocation = $payment->allocations()->sole();
$event = MobileEventReceipt::where('company_id', $company->id)->sole();
$operation = (clone $operations)->where('operation_ref', $receipt['operation_ref'])->sole();
$resumed = isset($data['profiles']);
if ($resumed && ((int) $operation->revision !== 3 || $operation->channel !== 'native'
    || DB::table('assistant_handoffs')->where('operation_ref', $operation->operation_ref)->exists())) {
    throw new RuntimeException('Expected one resumed native operation and no remaining handoff.');
}
if ($invoice->status !== SalesInvoice::STATUS_POSTED || $payment->is_reversed ||
    $invoice->public_id !== $receipt['invoice_id'] || $payment->public_id !== $receipt['payment_id'] ||
    $invoice->invoice_number !== $receipt['invoice_number'] || $payment->payment_number !== $receipt['payment_receipt_number'] ||
    $operation->state !== 'committed' || $operation->client_event_id !== $receipt['client_event_id'] ||
    $event->status !== 'completed' || $event->client_event_id !== $receipt['client_event_id'] ||
    !BigDecimal::of($invoice->grand_total_currency)->isEqualTo('168') || !BigDecimal::of($payment->amount)->isEqualTo('100') ||
    $allocation->sales_invoice_id !== $invoice->id || !BigDecimal::of($allocation->allocated_amount)->isEqualTo('100') ||
    StockMovement::where('company_id', $company->id)->where('movement_type', StockMovement::TYPE_SALE)->count() !== 4) {
    throw new RuntimeException('Original settlement proof mismatch.');
}
$expected = ['ST-301' => ['4', '24.00'], 'ST-302' => ['3', '12.00'], 'ST-303' => ['2', '18.00']];
$lines = $invoice->lines;
if ($lines->count() !== count($expected)) {
    throw new RuntimeException('Expected exactly three posted sale lines.');
}
foreach ($expected as $sku => [$quantity, $price]) {
    $product = Product::where('company_id', $company->id)->where('sku', $sku)->sole();
    $line = $lines->sole('product_id', $product->id);
    $movement = StockMovement::where('company_id', $company->id)->whereKey($line->stock_movement_id)->sole();
    if ($product->public_id !== $data['products'][$sku] || $line->product_sku !== $sku ||
        (int) $line->company_id !== (int) $company->id ||
        !BigDecimal::of($line->quantity)->isEqualTo($quantity) ||
        !BigDecimal::of($line->quantity_base)->isEqualTo($quantity) ||
        !BigDecimal::of($line->unit_price)->isEqualTo($price) ||
        !BigDecimal::of($line->line_total)->isEqualTo(BigDecimal::of($price)->multipliedBy($quantity)) ||
        $movement->movement_type !== StockMovement::TYPE_SALE || $movement->source_type !== 'sales_invoice' ||
        (int) $movement->source_id !== (int) $invoice->id || (int) $movement->product_id !== (int) $product->id ||
        !BigDecimal::of($movement->quantity_delta_base)->isEqualTo('-'.$quantity)) {
        throw new RuntimeException("Incorrect posted sale or stock movement for {$sku}.");
    }
}
if ($cashEnabled) {
    $expected = [
        'customer.receipt' => [CustomerPayment::class, 'payment_number', '50.00', Customer::class, 'customer_id', 'Al Nada Books'],
        'vendor.payment' => [VendorPayment::class, 'payment_number', '25.00', Vendor::class, 'vendor_id', 'Paper'],
        'expense.cash' => [Expense::class, 'expense_number', '30.25', ExpenseCategory::class, 'category_id', 'Electricity'],
        'account.transfer' => [MoneyTransfer::class, 'transfer_number', '20.00', MoneyAccount::class, 'to_money_account_id', 'Main Bank'],
    ];
    $refs = (clone $operations)->pluck('operation_ref');
    $delivery = DB::table('assistant_delivery_intents')->whereIn('operation_ref', $refs)->where('channel', 'native');
    if (array_column($work, 'action') !== array_keys($expected) || $operation->action_family !== 'sale.cash.partial'
        || (clone $delivery)->count() !== 5 + count($records) || (clone $delivery)->distinct()->count('operation_ref') !== 5 + count($records)) {
        throw new RuntimeException('Expected one native intent per committed operation.');
    }
    $drawer = MoneyAccount::where($scope)->where('name_en', 'Cash - ILS')->sole();
    foreach ($work as $result) {
        $action = $result['action'];
        [$class, $number, $amount, $partyClass, $partyKey, $name] = $expected[$action];
        $row = (clone $operations)->where('operation_ref', $result['operation_ref'])->sole();
        if ($row->action_family !== $action || $row->state !== 'committed' || (int) $row->revision !== 2
            || $row->channel !== 'native' || (int) $row->actor_id !== (int) $owner->id
            || $row->client_event_id !== $result['client_event_id'] || $row->request_key !== $result['request_key']
            || $row->payload_digest !== $result['payload_digest'] || $row->review_digest !== $result['review_digest']
            || $class::where($scope)->count() !== ($class === CustomerPayment::class ? 2 : 1)) {
            throw new RuntimeException('Cash operation evidence mismatch.');
        }
        $doc = $class::where($scope)->where('idempotency_key', 'assistant-work:'.$row->request_key)->sole();
        $party = $partyClass::where($scope)->whereKey($doc->$partyKey)->sole();
        $transfer = $class === MoneyTransfer::class;
        $terms = $result['terms'];
        if ($doc->public_id !== $result['document']['id'] || $doc->$number !== $result['document']['number']
            || !$doc->posting_batch_id || (int) $doc->created_by !== (int) $owner->id
            || ($class !== CustomerPayment::class && (int) $doc->posted_by !== (int) $owner->id)
            || ($class === Expense::class ? $doc->status !== Expense::STATUS_POSTED : $doc->is_reversed)
            || !BigDecimal::of($transfer ? $doc->from_amount : $doc->amount)->isEqualTo($amount)
            || ($transfer ? $doc->from_currency_code : $doc->currency_code) !== 'ILS'
            || (int) ($transfer ? $doc->from_money_account_id : $doc->money_account_id) !== (int) $drawer->id
            || $party->name_en !== $name || $party->public_id !== $terms['counterparty']['id']
            || $drawer->public_id !== $terms['account']['id'] || $terms['amount'] !== $amount
            || ($transfer && ($doc->to_currency_code !== 'ILS' || !BigDecimal::of($doc->to_amount)->isEqualTo($amount)))) {
            throw new RuntimeException('Recovered cash document does not match posted records.');
        }
        if (($transfer || $class === Expense::class) && ($terms['allocations'] !== []
            || !array_key_exists('unallocated', $terms) || $terms['unallocated'] !== null)) {
            throw new RuntimeException('Unexpected allocation on expense or internal transfer.');
        }
        if ($class === CustomerPayment::class) {
            $applied = $doc->allocations()->sole();
            if ((int) $applied->sales_invoice_id !== (int) $data['prior'] ||
                !BigDecimal::of($applied->allocated_amount)->isEqualTo($amount) || $terms['unallocated'] !== '0.00') {
                throw new RuntimeException('Incorrect prior invoice allocation.');
            }
        }
        if ($class === VendorPayment::class && ($doc->allocations()->exists() || $terms['unallocated'] !== $amount)) {
            throw new RuntimeException('Unexpected supplier allocation.');
        }
    }
}
if ($records) {
    $tables = ['customer.create' => 'customers', 'vendor.create' => 'vendors', 'product.create' => 'products',
        'quotation.draft' => 'quotations', 'sale.draft' => 'sales_invoices'];
    if (array_column($records, 'action') !== array_keys($tables)) {
        throw new RuntimeException('Missing record family.');
    }
    $effects = file($dir.'/record-effects', FILE_IGNORE_NEW_LINES);
    foreach (array_keys($records) as $i) {
        $expected = ['capabilities 200', 'prepare 200', 'revise 200'];
        if ($i === 0) {
            $expected[] = 'revise 200'; // Lost response, same revision.
        }
        foreach ([...$expected, 'confirm 200', 'status 403', 'status 200'] as $request) {
            $effect = json_decode(array_shift($effects) ?? '', true, flags: JSON_THROW_ON_ERROR);
            $added = array_fill(0, 7, 0);
            if ($request === 'confirm 200') {
                $added[$i] = 1;
                if ($i >= 3) {
                    $added[$i + 2] = 1; // Exactly one line for each draft.
                }
            }
            if ($effect['request'] !== 'POST '.$request || !$effect['unchanged'] || $effect['added'] !== $added
                || $effect['enabled'] !== !str_starts_with($request, 'status ')) {
                throw new RuntimeException('Record request, gate or database effects mismatch.');
            }
        }
    }
    if ($effects !== []) {
        throw new RuntimeException('Unexpected extra record requests.');
    }
    $unit = DB::table('units')->where($scope)->where('code', 'test-ream')->sole();
    $product = DB::table('products')->where($scope)->where('public_id', $data['products']['ST-301'])->sole();
    foreach ($records as $result) {
        $action = $result['action'];
        $row = (clone $operations)->where('operation_ref', $result['operation_ref'])->sole();
        if ($row->action_family !== $action || $row->state !== 'committed' || (int) $row->revision !== 2
            || $row->channel !== 'native' || (int) $row->actor_id !== (int) $owner->id
            || $row->client_event_id !== $result['client_event_id'] || $row->request_key !== $result['request_key']
            || $row->review_ref !== $result['review_ref'] || $row->payload_digest !== $result['payload_digest']
            || $row->review_digest !== $result['review_digest']) {
            throw new RuntimeException('Record operation identity mismatch.');
        }
        $item = DB::table($tables[$action])->where($scope)->where('public_id', $result['record']['id'])->sole();
        $number = match ($action) {
            'customer.create', 'vendor.create' => $item->code,
            'product.create' => $item->sku,
            'quotation.draft' => $item->quotation_number,
            'sale.draft' => null,
        };
        if ($item->created_by !== $owner->id || $number !== $result['record']['number']) {
            throw new RuntimeException('Saved record actor or number mismatch.');
        }
        if (str_ends_with($action, '.draft')) {
            $sale = $action === 'sale.draft';
            $line = DB::table($sale ? 'sales_invoice_lines' : 'quotation_lines')->where($scope)
                ->where($sale ? 'sales_invoice_id' : 'quotation_id', $item->id)->sole();
            $mapping = DB::table('product_units')->where('id', $line->product_unit_id)->sole();
            if ($item->status !== 'draft' || $item->customer_id !== $invoice->customer_id
                || $item->document_locale !== 'en' || $item->currency_code !== 'ILS'
                || ($sale && ($item->warehouse_id !== $invoice->warehouse_id || $item->invoice_number !== null
                    || $item->posting_batch_id !== null || $item->quotation_id !== null || $item->due_date !== null))
                || (!$sale && (!$number || $item->expiry_date !== null || $item->converted_to_invoice_id !== null))
                || $line->product_id !== $product->id || $mapping->product_id !== $product->id || $mapping->unit_id !== $unit->id
                || !BigDecimal::of($line->quantity)->isEqualTo(2) || !BigDecimal::of($line->unit_price)->isEqualTo(25)
                || $line->tax_rate_id !== null || !BigDecimal::of($line->line_tax)->isZero()
                || !BigDecimal::of($line->line_total)->isEqualTo(50)) {
                throw new RuntimeException('Saved draft header or line mismatch.');
            }
            foreach (['currency', 'base'] as $suffix) {
                if (!BigDecimal::of($item->{'subtotal_'.$suffix})->isEqualTo(50)
                    || !BigDecimal::of($item->{'tax_total_'.$suffix})->isZero()
                    || !BigDecimal::of($item->{'grand_total_'.$suffix})->isEqualTo(50)) {
                    throw new RuntimeException('Saved draft totals mismatch.');
                }
            }
        } elseif ($action === 'product.create') {
            $barcode = DB::table('product_barcodes')->where($scope)->where('product_id', $item->id)->sole();
            if ($item->sku !== 'BOOK-01' || $item->name_en !== 'Exercise book' || $item->name_ar !== null
                || !$item->active || !$item->track_stock || !$item->track_expiry || $item->product_type !== 'stock'
                || $item->base_unit_id !== $unit->id || $item->default_purchase_cost_base !== null
                || !BigDecimal::of($item->default_sale_price_base)->isEqualTo('4.00')
                || $barcode->barcode !== '0001234' || !$barcode->is_primary || $barcode->unit_id !== $unit->id) {
                throw new RuntimeException('Saved product mismatch.');
            }
        } else {
            $vendor = $action === 'vendor.create';
            if ($item->code !== ($vendor ? 'V-01' : 'C-01') || $item->phone !== '00501'
                || $item->name_ar !== ($vendor ? 'ورّاق' : null) || $item->name_en !== ($vendor ? null : 'Rose Books')
                || $item->preferred_locale !== ($vendor ? 'ar' : 'en') || $item->default_currency_code !== 'ILS'
                || $item->status !== 'active' || (!$vendor && $item->credit_limit !== null)) {
                throw new RuntimeException('Saved customer or vendor mismatch.');
            }
        }
    }
}
checkAssistantReconciliations($company);
if (isset($data['updates'])) {
    // This checkpoint runs in a fresh CLI process. The normal quotation transition
    // requires the authenticated fixture owner as well as the active company.
    auth()->setUser($owner);
    AssistantPlatformFixture::acceptQuotation($company, $owner, $records[3]['record']['id']);
}
echo json_encode(['original_receipt' => true, 'healthy_reconciliations' => 6, 'resumed_audio_sale' => $resumed, 'cash_documents' => count($work), 'saved_records' => count($records)], JSON_THROW_ON_ERROR);
