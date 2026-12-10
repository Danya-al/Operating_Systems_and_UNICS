// SPDX-License-Identifier: GPL-2.0-only
#include <linux/delay.h>
#include <linux/errno.h>
#include <linux/init.h>
#include <linux/kernel.h>
#include <linux/module.h>
#include <linux/mutex.h>
#include <linux/printk.h>
#include <linux/proc_fs.h>
#include <linux/random.h>
#include <linux/seq_file.h>
#include <linux/workqueue.h>

enum tsulab_job_state {
	TSULAB_QUEUED,
	TSULAB_RUNNING,
	TSULAB_DONE,
};

struct tsulab_job {
	struct work_struct work;
	unsigned int id;
	unsigned int stages;
	unsigned int delay_ms;
	unsigned int completed;
	enum tsulab_job_state state;
};

static const char * const tsulab_state_names[] = {
	[TSULAB_QUEUED] = "queued",
	[TSULAB_RUNNING] = "running",
	[TSULAB_DONE] = "done",
};

static struct tsulab_job tsulab_jobs[5];
static struct workqueue_struct *tsulab_queue;
static struct proc_dir_entry *tsulab_entry;
static DEFINE_MUTEX(tsulab_jobs_lock);

static void tsulab_run_job(struct work_struct *work)
{
	struct tsulab_job *job = container_of(work, struct tsulab_job, work);
	unsigned int stage;

	mutex_lock(&tsulab_jobs_lock);
	job->state = TSULAB_RUNNING;
	mutex_unlock(&tsulab_jobs_lock);

	for (stage = 1; stage <= job->stages; ++stage) {
		pr_info("tsulab: job %u, stage %u/%u\n",
			job->id, stage, job->stages);
		msleep(job->delay_ms);

		mutex_lock(&tsulab_jobs_lock);
		job->completed = stage;
		if (stage == job->stages)
			job->state = TSULAB_DONE;
		mutex_unlock(&tsulab_jobs_lock);
	}

	pr_info("tsulab: job %u finished\n", job->id);
}

static int tsulab_show(struct seq_file *seq, void *data)
{
	size_t i;

	seq_puts(seq, "id state completed total delay_ms\n");
	mutex_lock(&tsulab_jobs_lock);
	for (i = 0; i < ARRAY_SIZE(tsulab_jobs); ++i) {
		const struct tsulab_job *job = &tsulab_jobs[i];

		seq_printf(seq, "%u %s %u %u %u\n", job->id,
			   tsulab_state_names[job->state], job->completed,
			   job->stages, job->delay_ms);
	}
	mutex_unlock(&tsulab_jobs_lock);
	return 0;
}

static int tsulab_open(struct inode *inode, struct file *file)
{
	return single_open(file, tsulab_show, NULL);
}

static const struct proc_ops tsulab_ops = {
	.proc_open = tsulab_open,
	.proc_read = seq_read,
	.proc_lseek = seq_lseek,
	.proc_release = single_release,
};

static int __init tsulab_init(void)
{
	unsigned int i;

	tsulab_queue = alloc_ordered_workqueue("tsulab_queue", 0);
	if (!tsulab_queue)
		return -ENOMEM;

	for (i = 0; i < ARRAY_SIZE(tsulab_jobs); ++i) {
		struct tsulab_job *job = &tsulab_jobs[i];

		job->id = i + 1;
		job->stages = 2 + get_random_u32() % 3;
		job->delay_ms = 1000 + get_random_u32() % 501;
		job->state = TSULAB_QUEUED;
		INIT_WORK(&job->work, tsulab_run_job);
	}

	/* Publish the report together with the initial batch of queued jobs. */
	mutex_lock(&tsulab_jobs_lock);
	tsulab_entry = proc_create("tsulab", 0444, NULL, &tsulab_ops);
	if (!tsulab_entry) {
		mutex_unlock(&tsulab_jobs_lock);
		destroy_workqueue(tsulab_queue);
		pr_err("tsulab: could not create /proc/tsulab\n");
		return -ENOMEM;
	}

	pr_info("Welcome to the Tomsk State University\n");
	for (i = 0; i < ARRAY_SIZE(tsulab_jobs); ++i)
		queue_work(tsulab_queue, &tsulab_jobs[i].work);
	mutex_unlock(&tsulab_jobs_lock);
	return 0;
}

static void __exit tsulab_exit(void)
{
	size_t i;
	size_t finished = 0;

	proc_remove(tsulab_entry);
	flush_workqueue(tsulab_queue);
	destroy_workqueue(tsulab_queue);

	for (i = 0; i < ARRAY_SIZE(tsulab_jobs); ++i) {
		if (tsulab_jobs[i].state == TSULAB_DONE)
			++finished;
	}
	pr_info("tsulab: all jobs finished (%zu/%zu)\n",
		finished, ARRAY_SIZE(tsulab_jobs));
	pr_info("Tomsk State University forever!\n");
}

module_init(tsulab_init);
module_exit(tsulab_exit);

MODULE_LICENSE("GPL");
MODULE_DESCRIPTION("Staged workqueue jobs with progress in /proc/tsulab");
