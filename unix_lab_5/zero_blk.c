// SPDX-License-Identifier: GPL-2.0-only
#include <linux/blk-mq.h>
#include <linux/blkdev.h>
#include <linux/bvec.h>
#include <linux/err.h>
#include <linux/init.h>
#include <linux/module.h>
#include <linux/sizes.h>
#include <linux/string.h>
#include <linux/version.h>

#define ZERO_BLK_NAME "zero_blk"
#define ZERO_BLK_QUEUE_DEPTH 32

static struct blk_mq_tag_set zero_blk_tag_set;
static struct gendisk *zero_blk_disk;

static blk_status_t zero_blk_queue_rq(struct blk_mq_hw_ctx *hctx,
				     const struct blk_mq_queue_data *bd)
{
	struct request *rq = bd->rq;
	struct req_iterator iter;
	struct bio_vec segment;
	blk_status_t status = BLK_STS_NOTSUPP;

	blk_mq_start_request(rq);
	if (req_op(rq) == REQ_OP_READ) {
		rq_for_each_segment(segment, rq, iter)
			memzero_bvec(&segment);
		status = BLK_STS_OK;
	}
	blk_mq_end_request(rq, status);

	/* The request was accepted and has already been completed. */
	return BLK_STS_OK;
}

static const struct blk_mq_ops zero_blk_mq_ops = {
	.queue_rq = zero_blk_queue_rq,
};

static const struct block_device_operations zero_blk_fops = {
	.owner = THIS_MODULE,
};

static int __init zero_blk_init(void)
{
	struct gendisk *disk;
	int ret;

	ret = blk_mq_alloc_sq_tag_set(&zero_blk_tag_set, &zero_blk_mq_ops,
				     ZERO_BLK_QUEUE_DEPTH, 0);
	if (ret)
		return ret;

#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 9, 0)
	disk = blk_mq_alloc_disk(&zero_blk_tag_set, NULL, NULL);
#else
	disk = blk_mq_alloc_disk(&zero_blk_tag_set, NULL);
#endif
	if (IS_ERR(disk)) {
		ret = PTR_ERR(disk);
		goto free_tag_set;
	}

	strscpy(disk->disk_name, ZERO_BLK_NAME, sizeof(disk->disk_name));
	disk->fops = &zero_blk_fops;
	disk->flags |= GENHD_FL_NO_PART;
	set_capacity(disk, SZ_16M >> SECTOR_SHIFT);
	set_disk_ro(disk, true);

	ret = add_disk(disk);
	if (ret)
		goto put_disk;

	zero_blk_disk = disk;
	pr_info(ZERO_BLK_NAME ": read-only disk registered\n");
	return 0;

put_disk:
	put_disk(disk);
free_tag_set:
	blk_mq_free_tag_set(&zero_blk_tag_set);
	return ret;
}

static void __exit zero_blk_exit(void)
{
	del_gendisk(zero_blk_disk);
	put_disk(zero_blk_disk);
	blk_mq_free_tag_set(&zero_blk_tag_set);
	pr_info(ZERO_BLK_NAME ": disk removed\n");
}

module_init(zero_blk_init);
module_exit(zero_blk_exit);

MODULE_LICENSE("GPL");
MODULE_DESCRIPTION("Read-only block device that returns zero-filled data");
