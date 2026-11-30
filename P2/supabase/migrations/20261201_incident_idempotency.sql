begin;

-- Apply after 20260929_volunteer_workflows.sql; keep the P1 RPC signature.
revoke insert, update, delete on public.incidents from anon, authenticated;
grant select on public.incidents to authenticated;

create or replace function public.submit_incident_idempotent(
    incident_id uuid, incident_category text, incident_description text,
    incident_location_id text default null, incident_task_id text default null, incident_photo_path text default null
) returns setof public.incidents language plpgsql security definer set search_path = '' as $$
declare existing public.incidents;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if incident_id is null then raise exception 'Incident ID required'; end if;
    -- Serialize concurrent retries even before the first row exists.
    perform pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(incident_id::text, 0));
    select * into existing from public.incidents i where i.id=incident_id;
    if found then
        if existing.volunteer_id <> auth.uid() then raise exception 'Invalid incident ID'; end if;
        return next existing; return;
    end if;
    if incident_category is null or incident_category not in ('CROWD','SAFETY','MEDICAL','SIGNAGE','ACCESSIBILITY','OTHER') then raise exception 'Invalid category'; end if;
    if incident_description is null or char_length(btrim(incident_description)) not between 3 and 2000 then raise exception 'Description must contain 3-2000 characters'; end if;
    if incident_task_id is not null then
        perform 1 from public.tasks t where t.id=incident_task_id and t.volunteer_id=auth.uid() for share;
        if not found then raise exception 'Task not assigned to current user'; end if;
    end if;
    if incident_location_id is not null and not exists(select 1 from public.locations l where l.id=incident_location_id) then raise exception 'Location not found'; end if;
    if incident_photo_path is not null then
        -- Accept both P1 user/photo.ext and P2 user/incident/photo.ext paths.
        if incident_photo_path !~ ('^' || auth.uid()::text || '/([0-9a-f-]{36}/)?[0-9a-f-]{36}\.(jpg|png|webp)$') then raise exception 'Invalid photo path'; end if;
        perform 1 from storage.objects o where o.bucket_id='incident-photos' and o.name=incident_photo_path
            and (o.owner_id=auth.uid()::text or o.owner=auth.uid())
            and (o.metadata->>'mimetype') in ('image/jpeg','image/png','image/webp')
            and (o.metadata->>'size')::bigint between 1 and 5242880
            for update;
        if not found then raise exception 'Incident photo not uploaded'; end if;
    end if;
    insert into public.incidents(id,volunteer_id,category,description,location_id,task_id,photo_path)
    values(incident_id,auth.uid(),incident_category,btrim(incident_description),incident_location_id,incident_task_id,incident_photo_path) returning * into existing;
    return next existing;
end $$;
revoke all on function public.submit_incident_idempotent(uuid,text,text,text,text,text) from public, anon;
grant execute on function public.submit_incident_idempotent(uuid,text,text,text,text,text) to authenticated;

-- Old clients still work, but only upgraded clients can retain retry UUIDs.
create or replace function public.submit_incident(incident_category text, incident_description text, incident_location_id text default null, incident_task_id text default null, incident_photo_path text default null)
returns table(id text, submitted_at text, photo_path text) language sql security definer set search_path = '' as $$
    select i.id::text, i.submitted_at::text, i.photo_path from public.submit_incident_idempotent(
        gen_random_uuid(), incident_category, incident_description, incident_location_id, incident_task_id, incident_photo_path
    ) i;
$$;
revoke all on function public.submit_incident(text,text,text,text,text) from public, anon;
grant execute on function public.submit_incident(text,text,text,text,text) to authenticated;

drop policy if exists "volunteers delete own incident photos" on storage.objects;
drop policy if exists "delete orphan own incident photos" on storage.objects;
create policy "delete orphan own incident photos" on storage.objects for delete to authenticated using (
    bucket_id='incident-photos' and (storage.foldername(name))[1]=auth.uid()::text
    and not exists(select 1 from public.incidents i where i.photo_path=name)
);
-- Restrictive policy prevents another permissive policy from bypassing the guard.
drop policy if exists "protect referenced incident photos" on storage.objects;
create policy "protect referenced incident photos" on storage.objects as restrictive for delete to authenticated using (
    bucket_id <> 'incident-photos' or not exists(select 1 from public.incidents i where i.photo_path=name)
);

-- Recheck after the object row lock, including concurrent submit/delete requests.
create or replace function public.protect_incident_photo_delete() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
    if old.bucket_id='incident-photos' and exists(select 1 from public.incidents i where i.photo_path=old.name) then
        raise exception 'Submitted incident photo cannot be deleted';
    end if;
    return old;
end $$;
revoke all on function public.protect_incident_photo_delete() from public, anon, authenticated;
drop trigger if exists protect_incident_photo_delete on storage.objects;
create trigger protect_incident_photo_delete before delete on storage.objects
for each row execute function public.protect_incident_photo_delete();

notify pgrst, 'reload schema';
commit;
