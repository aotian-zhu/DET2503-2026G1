-- 保留已有签到；由服务端验证班次归属，并使用唯一约束处理并发扫码。
create or replace function public.check_in_with_qr(qr_payload text)
returns table(id text, checked_in_at text, duplicate boolean)
language plpgsql security definer set search_path = public, extensions as $$
declare
  payload_parts text[];
  checkpoint_uuid uuid;
  shift_key text;
  saved public.check_ins;
begin
  if auth.uid() is null then raise exception 'Authentication required'; end if;
  payload_parts := string_to_array(trim(qr_payload), ':');
  if cardinality(payload_parts) is distinct from 5
     or payload_parts[1] is distinct from 'arena-checkin'
     or payload_parts[2] is distinct from 'v1'
     or coalesce(trim(payload_parts[3]), '') = ''
     or coalesce(trim(payload_parts[5]), '') = '' then
    raise exception 'Invalid check-in QR code';
  end if;
  begin
    checkpoint_uuid := payload_parts[4]::uuid;
  exception when invalid_text_representation then
    raise exception 'Invalid check-in QR code';
  end;
  shift_key := payload_parts[3];
  if not exists (
    select 1 from public.checkpoints cp join public.shifts s on s.id = cp.shift_id
    where cp.id = checkpoint_uuid and cp.shift_id = shift_key and cp.active
      and cp.token_hash = encode(digest(payload_parts[5], 'sha256'), 'hex')
      and s.volunteer_id = auth.uid()
  ) then
    raise exception 'QR code is invalid or not assigned to your shift';
  end if;
  insert into public.check_ins(volunteer_id, shift_id, checkpoint_id)
  values(auth.uid(), shift_key, checkpoint_uuid)
  on conflict on constraint check_ins_volunteer_id_shift_id_checkpoint_id_key do nothing
  returning * into saved;
  if found then
    return query select saved.id::text, saved.checked_in_at::text, false;
  else
    select ci.* into strict saved from public.check_ins ci
    where ci.volunteer_id = auth.uid() and ci.shift_id = shift_key and ci.checkpoint_id = checkpoint_uuid;
    return query select saved.id::text, saved.checked_in_at::text, true;
  end if;
end $$;
revoke all on function public.check_in_with_qr(text) from public;
grant execute on function public.check_in_with_qr(text) to authenticated;
