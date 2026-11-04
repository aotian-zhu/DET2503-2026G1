begin;

create table if not exists public.task_submissions (
    id uuid primary key,
    task_id text not null references public.tasks(id),
    volunteer_id uuid not null references public.profiles(id),
    description text not null check (char_length(btrim(description)) between 3 and 2000),
    photo_path text,
    submitted_at timestamptz not null default clock_timestamp(),
    status text not null default 'PENDING' check (status in ('PENDING','APPROVED','CHANGES_REQUESTED')),
    feedback text,
    reviewed_at timestamptz
);
-- 兼容早期本地契约，保留全部历史记录。
alter table public.task_submissions drop constraint if exists task_submissions_status_check;
update public.task_submissions set status='PENDING' where status='SUBMITTED';
alter table public.task_submissions alter column status set default 'PENDING';
alter table public.task_submissions add constraint task_submissions_status_check check (status in ('PENDING','APPROVED','CHANGES_REQUESTED'));
create index if not exists task_submissions_task_history on public.task_submissions(task_id, submitted_at desc, id desc);
alter table public.task_submissions enable row level security;
revoke all on public.task_submissions from anon, authenticated;
grant select on public.task_submissions to authenticated;
drop policy if exists "volunteers read own task results" on public.task_submissions;
create policy "volunteers read own task results" on public.task_submissions for select to authenticated using (volunteer_id = auth.uid());

insert into storage.buckets(id,name,public,file_size_limit,allowed_mime_types)
values('task-results','task-results',false,5242880,array['image/jpeg','image/png','image/webp'])
on conflict(id) do update set public=false,file_size_limit=excluded.file_size_limit,allowed_mime_types=excluded.allowed_mime_types;
drop policy if exists "upload own task results" on storage.objects;
create policy "upload own task results" on storage.objects for insert to authenticated with check (
    bucket_id='task-results' and name ~ ('^' || auth.uid()::text || '/[0-9a-f-]{36}/[0-9a-f-]{36}\.(jpg|png|webp)$')
);
drop policy if exists "read own task results" on storage.objects;
create policy "read own task results" on storage.objects for select to authenticated using (bucket_id='task-results' and (storage.foldername(name))[1]=auth.uid()::text);
-- 仅清理未被成果引用的图片，客户端不能删除已提交附件。
drop policy if exists "delete orphan own task results" on storage.objects;
create policy "delete orphan own task results" on storage.objects for delete to authenticated using (
    bucket_id='task-results' and (storage.foldername(name))[1]=auth.uid()::text
    and not exists(select 1 from public.task_submissions s where s.photo_path=name)
);

create or replace function public.submit_task_result(result_id uuid, result_task_id text, result_description text, result_photo_path text default null)
returns setof public.task_submissions language plpgsql security definer set search_path = '' as $$
declare existing public.task_submissions; task_state text; latest_status text;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    select t.status into task_state from public.tasks t where t.id=result_task_id and t.volunteer_id=auth.uid() for update;
    if not found then raise exception 'Task not assigned to current user'; end if;
    -- 先查幂等 UUID，再检查完成及审核状态，兼容首次响应丢失。
    select * into existing from public.task_submissions s where s.id=result_id;
    if found then
        if existing.volunteer_id <> auth.uid() or existing.task_id <> result_task_id then raise exception 'Invalid submission ID'; end if;
        return next existing; return;
    end if;
    if task_state <> 'DONE' then raise exception 'Complete the task before submitting a result'; end if;
    select s.status into latest_status from public.task_submissions s where s.task_id=result_task_id order by s.submitted_at desc, s.id desc limit 1;
    if latest_status in ('PENDING','APPROVED') then raise exception 'Result is already submitted or approved'; end if;
    if result_id is null or result_description is null or char_length(btrim(result_description)) not between 3 and 2000 then raise exception 'Description must contain 3-2000 characters'; end if;
    if result_photo_path is not null then
        if result_photo_path !~ ('^' || auth.uid()::text || '/' || result_id::text || '/[0-9a-f-]{36}\.(jpg|png|webp)$') then raise exception 'Invalid result photo path'; end if;
        -- 锁定图片，避免成果引用提交前被并发清理。
        perform 1 from storage.objects o where o.bucket_id='task-results' and o.name=result_photo_path
            and (o.owner_id=auth.uid()::text or o.owner=auth.uid())
            and (o.metadata->>'mimetype') in ('image/jpeg','image/png','image/webp')
            and (o.metadata->>'size')::bigint between 1 and 5242880
            for update;
        if not found then raise exception 'Result photo not uploaded'; end if;
    end if;
    insert into public.task_submissions(id,task_id,volunteer_id,description,photo_path)
    values(result_id,result_task_id,auth.uid(),btrim(result_description),result_photo_path) returning * into existing;
    return next existing;
end $$;
revoke all on function public.submit_task_result(uuid,text,text,text) from public;
grant execute on function public.submit_task_result(uuid,text,text,text) to authenticated;

-- 保持任务 RPC 签名及分配校验，并与成果提交串行化。
drop policy if exists "volunteers update own tasks" on public.tasks;
revoke update on public.tasks from authenticated;
create or replace function public.update_own_task_status(task_id text, new_status text)
returns void language plpgsql security definer set search_path = '' as $$
declare latest_status text;
begin
    if auth.uid() is null then raise exception 'Authentication required'; end if;
    if new_status is null or new_status not in ('TODO','IN_PROGRESS','DONE') then raise exception 'Invalid task status'; end if;
    perform 1 from public.tasks t where t.id=task_id and t.volunteer_id=auth.uid() for update;
    if not found then raise exception 'Task not found or not assigned to current user'; end if;
    select s.status into latest_status from public.task_submissions s where s.task_id=update_own_task_status.task_id order by s.submitted_at desc, s.id desc limit 1;
    if new_status <> 'DONE' and latest_status in ('PENDING','APPROVED') then raise exception 'Submitted or approved result prevents reopening'; end if;
    update public.tasks t set status=new_status where t.id=task_id and t.volunteer_id=auth.uid();
end $$;
revoke all on function public.update_own_task_status(text,text) from public;
grant execute on function public.update_own_task_status(text,text) to authenticated;

notify pgrst, 'reload schema';
commit;
